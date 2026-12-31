package dev.icode.mobile.data.voice.local

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import dev.icode.mobile.domain.voice.TurnEndRules

/** Per-frame voice activity detector operating on 512-sample (32 ms @ 16 kHz) windows (#80). */
internal interface SpeechActivityDetector : AutoCloseable {
    fun speechProbability(frame512: FloatArray): Float
}

/**
 * Wraps Silero VAD v6.2 with its required 64-sample left context prefix carried across windows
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
        input.copyInto(input, 0, SileroVadDetector.VAD_WINDOW, input.size)
        return probability
    }

    override fun close() = free()
}

/** Silero VAD v6.2 (MIT, 2 MB), shipped in the APK: hearing speech never waits on a download. */
internal object SileroVadDetector {
    const val VAD_WINDOW = 512
    const val VAD_CONTEXT = 64
    private const val MODEL = "voice/silero_vad_v6.2.onnx"

    /** The model itself, for a recognizer that brings its own way to run it. */
    fun bytes(assets: AssetManager): ByteArray = assets.open(MODEL).use { it.readBytes() }

    fun open(assets: AssetManager): SpeechActivityDetector {
        val vad = Vad(
            assetManager = assets,
            config = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = MODEL,
                    windowSize = VAD_WINDOW,
                ),
                sampleRate = TurnEndRules.MIC_SAMPLE_RATE,
                numThreads = 1,
            ),
        )
        return ContextWindowVad(
            compute = vad::compute,
            free = vad::release,
        )
    }
}
