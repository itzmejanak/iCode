package dev.icode.mobile.data.voice.local

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.LocalSttKind
import dev.icode.mobile.domain.voice.TurnEndRules
import java.io.File
import java.util.Locale

/** One of `sherpa-onnx`'s recognizers (#80), loaded from [store] for [language]. */
internal class SherpaAsr(private val spec: LocalModelSpec, private val language: String, private val store: LocalModelStore) : LoadedRecognizer {
    private val recognizer = OfflineRecognizer(assetManager = null, config = OfflineRecognizerConfig(modelConfig = modelConfig(Locale.forLanguageTag(language).language)))

    override fun transcribe(samples: FloatArray): String {
        val stream = recognizer.createStream()
        return try {
            // Told the language, Qwen3-ASR does not guess it; sherpa-onnx 2.0.2 sometimes runs on past its end mark.
            if (spec.sttKind == LocalSttKind.Qwen3Asr) {
                stream.setOption("language", Locale.forLanguageTag(language).getDisplayLanguage(Locale.ENGLISH))
            }
            stream.acceptWaveform(samples, TurnEndRules.MIC_SAMPLE_RATE)
            recognizer.decode(stream)
            recognizer.getResult(stream).text.substringBefore("<|endoftext|>").trim()
        } finally {
            stream.release()
        }
    }

    override fun release() = recognizer.release()

    private fun modelConfig(language: String): OfflineModelConfig {
        fun path(index: Int) = store.fileOf(spec, spec.requiredFiles[index]).path
        return when (checkNotNull(spec.sttKind) { "${spec.name} does not recognize speech" }) {
            LocalSttKind.TinyAsr -> error("TinyASR is not one of sherpa-onnx's")
            LocalSttKind.SenseVoice -> OfflineModelConfig(
                senseVoice = OfflineSenseVoiceModelConfig(model = path(0), language = language, useInverseTextNormalization = true),
                tokens = path(1),
                numThreads = THREADS,
            )
            LocalSttKind.Qwen3Asr -> OfflineModelConfig(
                // Room for about 90 s of speech and its words; the defaults hold half a minute.
                qwen3Asr = OfflineQwen3AsrModelConfig(
                    convFrontend = path(0), encoder = path(1), decoder = path(2),
                    tokenizer = File(store.modelDir(spec), "tokenizer").path, maxTotalLen = 2048, maxNewTokens = 512,
                ),
                numThreads = THREADS,
            )
            LocalSttKind.ParakeetNeMo -> OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(encoder = path(0), decoder = path(1), joiner = path(2)),
                tokens = path(3), modelType = "nemo_transducer", numThreads = THREADS,
            )
        }
    }

    private companion object {
        const val THREADS = 4
    }
}
