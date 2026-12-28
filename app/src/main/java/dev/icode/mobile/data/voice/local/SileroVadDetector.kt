package dev.icode.mobile.data.voice.local

import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import dev.icode.mobile.domain.voice.PcmRingBuffer
import dev.icode.mobile.domain.voice.TurnEndRules
import java.io.File

/** Per-frame voice activity detector operating on 512-sample (32 ms @ 16 kHz) windows (#80). */
internal interface SpeechActivityDetector : AutoCloseable {
    fun speechProbability(frame512: FloatArray): Float
}

/**
 * Wraps Silero VAD v5/v6.2 with its required 64-sample left context prefix carried across windows
 * (sherpa-onnx's `Vad.compute` forwards only the array given). Adapted from
 * AlexanderDetkov/droid `Detector` (GPL-3.0).
 */
internal class ContextWindowVad(
    private val compute: (FloatArray) -> Float,
    private val free: () -> Unit,
    private val contextSamples: Int = SileroVadDetector.VAD_CONTEXT,
) : SpeechActivityDetector {
    private val input = FloatArray(contextSamples + SileroVadDetector.VAD_WINDOW)

    override fun speechProbability(frame512: FloatArray): Float {
        require(frame512.size == SileroVadDetector.VAD_WINDOW) {
            "Expected ${SileroVadDetector.VAD_WINDOW} samples, got ${frame512.size}"
        }
        frame512.copyInto(input, contextSamples)
        val probability = compute(input)
        if (contextSamples > 0) {
            input.copyInto(input, 0, SileroVadDetector.VAD_WINDOW, input.size)
        }
        return probability
    }

    override fun close() = free()
}

/** Lightweight adaptive energy fallback used only when no Silero ONNX model is installed yet. */
internal class EnergyFallbackVad : SpeechActivityDetector {
    private var noiseFloor = 0.012f
    private var warmedFrames = 0

    override fun speechProbability(frame512: FloatArray): Float {
        val level = PcmRingBuffer.rms(frame512)
        if (warmedFrames < WARMUP_FRAMES) {
            warmedFrames++
            noiseFloor = noiseFloor * 0.7f + level * 0.3f
            return 0f
        }
        val ratio = level / maxOf(noiseFloor, 0.004f)
        if (ratio < 1.8f) {
            noiseFloor = noiseFloor * 0.94f + level * 0.06f
        }
        return ((ratio - 1.5f) / 3.0f).coerceIn(0f, 1f)
    }

    override fun close() = Unit

    private companion object {
        const val WARMUP_FRAMES = 8
    }
}

internal object SileroVadDetector {
    const val VAD_WINDOW = 512
    const val VAD_CONTEXT = 64

    fun open(modelFile: File, isV5OrNewer: Boolean = true): SpeechActivityDetector {
        val vad = Vad(
            config = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = modelFile.path,
                    windowSize = VAD_WINDOW,
                ),
                sampleRate = TurnEndRules.MIC_SAMPLE_RATE,
                numThreads = 1,
            ),
        )
        return ContextWindowVad(
            compute = vad::compute,
            free = vad::release,
            contextSamples = if (isV5OrNewer) VAD_CONTEXT else 0,
        )
    }
}
