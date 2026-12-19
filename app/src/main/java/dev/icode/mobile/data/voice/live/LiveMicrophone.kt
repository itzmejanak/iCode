package dev.icode.mobile.data.voice.live

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import dev.icode.mobile.data.voice.speech.SpeechMicrophone
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive

/** Low-latency full-duplex PCM microphone stream for live voice conversations (Issue #67). */
internal interface LiveAudioSource {
    /** Emits 20ms 16-bit mono PCM frames at [rate] Hz and reports whether hardware AEC is active. */
    fun frames(rate: Int, onAec: (Boolean) -> Unit = {}): Flow<ByteArray>

    companion object {
        const val FRAME_MILLIS = 20
    }
}

/**
 * Full-duplex Android microphone configured with [MediaRecorder.AudioSource.VOICE_COMMUNICATION]
 * and hardware [AcousticEchoCanceler] + [NoiseSuppressor] so the assistant can keep listening
 * during playback and detect human barge-in without hearing its own voice (#67, #68).
 */
internal class AndroidLiveMicrophone(
    private val muted: () -> Boolean,
    private val onLevel: (Float) -> Unit = {},
) : LiveAudioSource {
    @SuppressLint("MissingPermission")
    override fun frames(rate: Int, onAec: (Boolean) -> Unit): Flow<ByteArray> = flow {
        // Android hardware AcousticEchoCanceler DSPs support 16 kHz / 48 kHz reliably but often
        // reject 24 kHz sessions; capture at 48 kHz and downsample 2:1 for 24 kHz consumers.
        val recordRate = when {
            rate == 16_000 && AudioRecord.getMinBufferSize(16_000, MONO, PCM16) > 0 -> 16_000
            FALLBACK_RATE % rate == 0 && AudioRecord.getMinBufferSize(FALLBACK_RATE, MONO, PCM16) > 0 -> FALLBACK_RATE
            AudioRecord.getMinBufferSize(rate, MONO, PCM16) > 0 -> rate
            else -> FALLBACK_RATE
        }
        val step = (recordRate / rate).coerceAtLeast(1)
        val frameBytes = recordRate * LiveAudioSource.FRAME_MILLIS / 1000 * 2
        val minBuf = AudioRecord.getMinBufferSize(recordRate, MONO, PCM16)
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            recordRate,
            MONO,
            PCM16,
            maxOf(minBuf, frameBytes * 6),
        )
        var aec: AcousticEchoCanceler? = null
        var ns: NoiseSuppressor? = null
        try {
            if (record.state != AudioRecord.STATE_INITIALIZED) throw IOException("The microphone could not be opened")
            if (AcousticEchoCanceler.isAvailable()) {
                aec = runCatching { AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
            }
            if (NoiseSuppressor.isAvailable()) {
                ns = runCatching { NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
            }
            onAec(aec?.enabled == true)
            record.startRecording()
            val buffer = ByteArray(frameBytes)
            while (currentCoroutineContext().isActive) {
                var filled = 0
                while (filled < frameBytes && currentCoroutineContext().isActive) {
                    val read = record.read(buffer, filled, frameBytes - filled)
                    if (read < 0) throw IOException("The microphone could not be read ($read)")
                    filled += read
                }
                if (filled < frameBytes) break
                if (muted()) {
                    onLevel(0f)
                    continue
                }
                val frame = if (step == 1) buffer.copyOf() else SpeechMicrophone.downsample(buffer, step)
                onLevel(SpeechMicrophone.pcmLevel(frame))
                emit(frame)
            }
        } finally {
            onLevel(0f)
            onAec(false)
            runCatching { ns?.release() }
            runCatching { aec?.release() }
            if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) runCatching { record.stop() }
            runCatching { record.release() }
        }
    }.flowOn(Dispatchers.IO)

    private companion object {
        const val MONO = AudioFormat.CHANNEL_IN_MONO
        const val PCM16 = AudioFormat.ENCODING_PCM_16BIT
        const val FALLBACK_RATE = 48_000
    }
}

/**
 * Adaptive energy voice-activity detector for mid-sentence barge-in during playback.
 * Requires sustained speech energy above both a minimum perceptual floor and the rolling
 * ambient noise floor so brief clicks, breathing, or echo residuals never false-trigger.
 */
internal class BargeInDetector(
    private val minSpeechLevel: Float = DEFAULT_MIN_LEVEL,
    private val marginOverNoise: Float = DEFAULT_MARGIN,
    private val requiredFrames: Int = DEFAULT_REQUIRED_FRAMES,
) {
    private var noiseFloor = INITIAL_NOISE
    private var speechStreak = 0
    private var warmedUp = 0

    fun reset() {
        noiseFloor = INITIAL_NOISE
        speechStreak = 0
        warmedUp = 0
    }

    /** Feeds one 20ms frame's perceptual level (`0f..1f`); returns true once sustained barge-in is confirmed. */
    fun observe(level: Float): Boolean {
        if (warmedUp < WARMUP_FRAMES) {
            warmedUp++
            noiseFloor = noiseFloor * 0.7f + level * 0.3f
            return false
        }
        val threshold = maxOf(minSpeechLevel, noiseFloor + marginOverNoise)
        if (level >= threshold) {
            speechStreak++
            if (speechStreak >= requiredFrames) {
                speechStreak = 0
                return true
            }
        } else {
            speechStreak = (speechStreak - 1).coerceAtLeast(0)
            noiseFloor = noiseFloor * NOISE_DECAY + level * (1f - NOISE_DECAY)
        }
        return false
    }

    internal companion object {
        /** ~240ms of sustained speech at 20ms/frame. */
        const val DEFAULT_REQUIRED_FRAMES = 12
        const val DEFAULT_MIN_LEVEL = 0.42f
        const val DEFAULT_MARGIN = 0.22f
        const val INITIAL_NOISE = 0.12f
        const val WARMUP_FRAMES = 8
        const val NOISE_DECAY = 0.94f
    }
}
