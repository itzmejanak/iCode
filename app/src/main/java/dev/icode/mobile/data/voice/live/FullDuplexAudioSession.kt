package dev.icode.mobile.data.voice.live

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Process
import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.data.voice.local.SileroVadDetector
import dev.icode.mobile.data.voice.local.SpeechActivityDetector
import dev.icode.mobile.domain.voice.PcmAudio
import dev.icode.mobile.domain.voice.TurnEndRules
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** One 32 ms (512-sample @ 16 kHz) full-duplex audio frame with VAD and DSP metadata (#80). */
internal class LiveAudioFrame(
    val samples: FloatArray,
    val rms: Float,
    val level: Float,
    val vadProb: Float,
    val aecActive: Boolean,
    val timestampNs: Long,
)

/** Hardware audio effect attachment state reported by [FullDuplexAudioSession]. */
internal data class AudioDspStatus(val aec: Boolean, val ns: Boolean, val agc: Boolean)

/**
 * Full-duplex 16 kHz mono capture on a dedicated `THREAD_PRIORITY_URGENT_AUDIO` thread (#80), shared
 * by everyone who listens at once ([SharedCapture]): prefers active Bluetooth headset mics on API 31+,
 * and scores every 512-sample window for speech.
 *
 * It is the phone's call microphone, whose hardware AEC/NS/AGC keep out what the phone itself plays:
 * the assistant's voice and another app's. So it alone tells whether somebody speaks. But it also cuts
 * the user's voice up while anything plays: on the owner's phone a sentence said over a video had next
 * to nothing left above 1 kHz, and no recognizer found a word in it. So while [plain], another app
 * playing and iCode silent, the words are taken from the plain microphone, open beside it.
 */
internal class FullDuplexAudioSession(
    private val context: Context,
    scope: CoroutineScope,
    private val muted: () -> Boolean = { false },
    private val plain: () -> Boolean = { false },
    private val onLevel: (Float) -> Unit = {},
    private val onDsp: (AudioDspStatus) -> Unit = {},
) {
    private val shared = SharedCapture(scope, capture())

    /** What the microphone hears from now on; with [lead], preceded by what it heard just before ([SharedCapture]). */
    fun frames(lead: Boolean = false): Flow<LiveAudioFrame> = shared.frames(lead)

    private fun capture(): Flow<LiveAudioFrame> = callbackFlow {
        val stopping = AtomicBoolean(false)
        val audioManager = context.applicationContext.getSystemService(AudioManager::class.java)
        val sampleRate = TurnEndRules.MIC_SAMPLE_RATE
        val frameSamples = SileroVadDetector.VAD_WINDOW
        val frameBytes = frameSamples * 2
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, MONO, PCM16)
        // Half a second, so that opening the second microphone loses nothing of the first.
        val bufferSize = maxOf(minBuf, frameBytes * 16)

        val worker = thread(name = "icode-live-audio", isDaemon = true) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            var detector: SpeechActivityDetector? = null
            var beside: Beside? = null
            try {
                detector = SileroVadDetector.open(context.applicationContext.assets)
                beside = Beside { open(plain = true, sampleRate, bufferSize, audioManager) }
                open(plain = false, sampleRate, bufferSize, audioManager).use { microphone ->
                    onDsp(microphone.dsp)
                    microphone.start()
                    while (!stopping.get()) {
                        val buffer = microphone.read(frameBytes, stopping) ?: break
                        val clear = beside.read(plain() && !muted(), frameBytes, stopping)
                        if (muted()) {
                            onLevel(0f)
                            continue
                        }
                        val floats = PcmAudio.toFloat(buffer)
                        val rms = PcmAudio.rms(floats)
                        val level = PcmAudio.level(rms)
                        val vadProb = detector.speechProbability(floats)
                        onLevel(level)
                        trySend(
                            LiveAudioFrame(
                                samples = clear ?: floats,
                                rms = rms,
                                level = level,
                                vadProb = vadProb,
                                aecActive = microphone.dsp.aec,
                                timestampNs = System.nanoTime(),
                            ),
                        )
                    }
                }
            } catch (failure: Exception) {
                if (!stopping.get()) close(failure)
            } finally {
                beside?.close()
                onLevel(0f)
                onDsp(AudioDspStatus(aec = false, ns = false, agc = false))
                runCatching { detector?.close() }
            }
        }

        awaitClose {
            stopping.set(true)
            worker.interrupt()
            runCatching { worker.join(500L) }
        }
    }

    /** The plain microphone beside the call's, open only while it is wanted. A phone that gives only one goes on with that. */
    private inner class Beside(private val open: () -> Opened) {
        private var microphone: Opened? = null
        private var refused = false

        /** The frames the call microphone still has from while this one was opened. */
        private var behind = 0

        /** What it hears in the next [bytes]; null while it is not wanted, or gives nothing. */
        fun read(wanted: Boolean, bytes: Int, stopping: AtomicBoolean): FloatArray? {
            if (!wanted) {
                close()
                return null
            }
            if (refused) return null
            return runCatching {
                val from = microphone ?: run {
                    val began = System.nanoTime()
                    open().also {
                        microphone = it
                        it.start()
                        behind = ((System.nanoTime() - began) / FRAME_NANOS).toInt()
                        BackendLog.i("Voice", "Both microphones are open, after $behind frames")
                    }
                }
                if (behind > 0) {
                    behind--
                    return null
                }
                from.read(bytes, stopping)?.let(PcmAudio::toFloat)?.takeIf { heard -> heard.any { it != 0f } }
            }.getOrElse { problem ->
                BackendLog.i("Voice", "Only the call microphone is open: ${problem.message}")
                close()
                refused = true
                null
            }
        }

        fun close() {
            microphone?.close()
            microphone = null
            refused = false
        }
    }

    /** One just given back may need a moment before it opens again. */
    private fun open(plain: Boolean, sampleRate: Int, bufferSize: Int, audioManager: AudioManager?): Opened {
        repeat(OPEN_TRIES) {
            val opened = Opened(plain, sampleRate, bufferSize, audioManager)
            if (opened.usable) return opened
            opened.close()
            Thread.sleep(OPEN_AGAIN_MILLIS)
        }
        throw IOException("The microphone could not be opened")
    }

    /** The microphone, opened as it is ([plain]) or as a call's, with the effects that keep the phone's own voice out. */
    @SuppressLint("MissingPermission")
    private inner class Opened(plain: Boolean, sampleRate: Int, bufferSize: Int, audioManager: AudioManager?) : AutoCloseable {
        private val record = AudioRecord(
            if (plain) MediaRecorder.AudioSource.VOICE_RECOGNITION else MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            sampleRate,
            MONO,
            PCM16,
            bufferSize,
        )
        val usable = record.state == AudioRecord.STATE_INITIALIZED
        private val effects = !plain && usable
        private val aec = effect(AcousticEchoCanceler.isAvailable()) { AcousticEchoCanceler.create(record.audioSessionId) }
        private val ns = effect(NoiseSuppressor.isAvailable()) { NoiseSuppressor.create(record.audioSessionId) }
        private val agc = effect(AutomaticGainControl.isAvailable()) { AutomaticGainControl.create(record.audioSessionId) }
        val dsp = AudioDspStatus(aec = aec?.enabled == true, ns = ns?.enabled == true, agc = agc?.enabled == true)

        init {
            if (usable) preferActiveHeadsetInput(audioManager, record)
        }

        fun start() {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IOException("The microphone could not start recording")
        }

        /** The next [bytes]; null when it was told to stop meanwhile. */
        fun read(bytes: Int, stopping: AtomicBoolean): ByteArray? {
            val buffer = ByteArray(bytes)
            var filled = 0
            while (filled < bytes) {
                if (stopping.get()) return null
                val read = record.read(buffer, filled, bytes - filled, AudioRecord.READ_BLOCKING)
                if (read < 0) throw IOException("The microphone could not be read ($read)")
                filled += read
            }
            return buffer
        }

        override fun close() {
            listOf(agc, ns, aec).forEach { runCatching { it?.release() } }
            if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) runCatching { record.stop() }
            runCatching { record.release() }
        }

        private fun <T : AudioEffect> effect(available: Boolean, create: () -> T?): T? =
            if (!effects || !available) null else runCatching { create()?.apply { enabled = true } }.getOrNull()
    }

    private fun preferActiveHeadsetInput(audioManager: AudioManager?, record: AudioRecord) {
        if (audioManager == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val comm = runCatching { audioManager.communicationDevice }.getOrNull() ?: return
        if (comm.type !in HEADSET_TYPES) return
        val matchingInput = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
                .firstOrNull { it.type == comm.type && it.address == comm.address }
        }.getOrNull() ?: return
        runCatching { record.setPreferredDevice(matchingInput) }
    }

    private companion object {
        const val MONO = AudioFormat.CHANNEL_IN_MONO
        const val FRAME_NANOS = 32_000_000L
        const val OPEN_TRIES = 3
        const val OPEN_AGAIN_MILLIS = 100L
        const val PCM16 = AudioFormat.ENCODING_PCM_16BIT
        val HEADSET_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
        )
    }
}
