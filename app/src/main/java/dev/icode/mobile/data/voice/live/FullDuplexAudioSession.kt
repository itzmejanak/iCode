package dev.icode.mobile.data.voice.live

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Process
import dev.icode.mobile.data.voice.local.EnergyFallbackVad
import dev.icode.mobile.data.voice.local.SileroVadDetector
import dev.icode.mobile.data.voice.local.SpeechActivityDetector
import dev.icode.mobile.domain.voice.PcmRingBuffer
import dev.icode.mobile.domain.voice.TurnEndRules
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** One 32 ms (512-sample @ 16 kHz) full-duplex audio frame with VAD and DSP metadata (#80). */
internal class LiveAudioFrame(
    val samples: FloatArray,
    val pcm16: ByteArray,
    val rms: Float,
    val level: Float,
    val vadProb: Float,
    val aecActive: Boolean,
    val timestampNs: Long,
)

/** Hardware audio effect attachment state reported by [FullDuplexAudioSession]. */
internal data class AudioDspStatus(val aec: Boolean, val ns: Boolean, val agc: Boolean)

/**
 * Persistent full-duplex 16 kHz mono capture engine running on a dedicated
 * `THREAD_PRIORITY_URGENT_AUDIO` thread (#80).
 *
 * Keeps a 600 ms [PcmRingBuffer] pre-roll so barge-in and turn switches never clip the user's
 * first words, attaches hardware AEC/NS/AGC, prefers active Bluetooth headset mics on API 31+,
 * and scores every 512-sample window through [SpeechActivityDetector].
 */
internal class FullDuplexAudioSession(
    private val context: Context,
    private val detectorFactory: () -> SpeechActivityDetector = { EnergyFallbackVad() },
    private val muted: () -> Boolean = { false },
    private val onLevel: (Float) -> Unit = {},
    private val onDsp: (AudioDspStatus) -> Unit = {},
) {
    private val preRoll = PcmRingBuffer(PcmRingBuffer.DEFAULT_CAPACITY_SAMPLES)

    /** Returns up to the last 600 ms of chronological 16 kHz mono float PCM (e.g., pre-barge-in audio). */
    fun snapshotPreRoll(): FloatArray = preRoll.snapshot()

    fun clearPreRoll() = preRoll.clear()

    @SuppressLint("MissingPermission")
    fun captureFrames(): Flow<LiveAudioFrame> = callbackFlow {
        val stopping = AtomicBoolean(false)
        val audioManager = context.applicationContext.getSystemService(AudioManager::class.java)
        val sampleRate = TurnEndRules.MIC_SAMPLE_RATE
        val frameSamples = SileroVadDetector.VAD_WINDOW
        val frameBytes = frameSamples * 2
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, MONO, PCM16)
        val bufferSize = maxOf(minBuf, frameBytes * 8)

        val worker = thread(name = "icode-live-audio", isDaemon = true) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            var record: AudioRecord? = null
            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            var agc: AutomaticGainControl? = null
            var detector: SpeechActivityDetector? = null
            try {
                val created = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sampleRate,
                    MONO,
                    PCM16,
                    bufferSize,
                )
                record = created
                if (created.state != AudioRecord.STATE_INITIALIZED) {
                    throw IOException("The microphone could not be opened")
                }
                preferActiveHeadsetInput(audioManager, created)
                if (AcousticEchoCanceler.isAvailable()) {
                    aec = runCatching { AcousticEchoCanceler.create(created.audioSessionId)?.apply { enabled = true } }.getOrNull()
                }
                if (NoiseSuppressor.isAvailable()) {
                    ns = runCatching { NoiseSuppressor.create(created.audioSessionId)?.apply { enabled = true } }.getOrNull()
                }
                if (AutomaticGainControl.isAvailable()) {
                    agc = runCatching { AutomaticGainControl.create(created.audioSessionId)?.apply { enabled = true } }.getOrNull()
                }
                val aecOn = aec?.enabled == true
                onDsp(AudioDspStatus(aec = aecOn, ns = ns?.enabled == true, agc = agc?.enabled == true))
                detector = detectorFactory()
                created.startRecording()
                if (created.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    throw IOException("The microphone could not start recording")
                }

                val buffer = ByteArray(frameBytes)
                while (!stopping.get()) {
                    var filled = 0
                    while (filled < frameBytes && !stopping.get()) {
                        val read = created.read(buffer, filled, frameBytes - filled, AudioRecord.READ_BLOCKING)
                        if (read < 0) throw IOException("The microphone could not be read ($read)")
                        if (read == 0) continue
                        filled += read
                    }
                    if (stopping.get() || filled < frameBytes) break
                    if (muted()) {
                        onLevel(0f)
                        continue
                    }
                    val copy = buffer.copyOf()
                    val floats = PcmRingBuffer.pcm16ToFloat(copy)
                    preRoll.write(floats)
                    val rms = PcmRingBuffer.rms(floats)
                    val level = PcmRingBuffer.perceptualLevel(rms)
                    val vadProb = detector.speechProbability(floats)
                    onLevel(level)
                    trySend(
                        LiveAudioFrame(
                            samples = floats,
                            pcm16 = copy,
                            rms = rms,
                            level = level,
                            vadProb = vadProb,
                            aecActive = aecOn,
                            timestampNs = System.nanoTime(),
                        ),
                    )
                }
            } catch (failure: Exception) {
                if (!stopping.get()) close(failure)
            } finally {
                onLevel(0f)
                onDsp(AudioDspStatus(aec = false, ns = false, agc = false))
                runCatching { detector?.close() }
                runCatching { agc?.release() }
                runCatching { ns?.release() }
                runCatching { aec?.release() }
                record?.let { rec ->
                    if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) runCatching { rec.stop() }
                    runCatching { rec.release() }
                }
            }
        }

        awaitClose {
            stopping.set(true)
            worker.interrupt()
            runCatching { worker.join(500L) }
        }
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
        const val PCM16 = AudioFormat.ENCODING_PCM_16BIT
        val HEADSET_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
        )
    }
}
