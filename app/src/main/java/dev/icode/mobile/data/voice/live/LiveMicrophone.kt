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
