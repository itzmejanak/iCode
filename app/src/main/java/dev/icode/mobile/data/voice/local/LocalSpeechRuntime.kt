package dev.icode.mobile.data.voice.local

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.LocalSttKind
import dev.icode.mobile.domain.voice.TurnEndRules
import java.io.File
import java.util.Locale

/** One recognizer for one language, behind `sherpa-onnx`, so [LocalSpeechEngine] stays JVM-testable (#80). */
internal interface LocalAsrBackend {
    /** Loads what the first transcript needs, so it is ready by the time the user stops talking. */
    fun warmUp() = Unit

    fun transcribe(samples: FloatArray): String
}

/**
 * Owns the native recognizer and Smart Turn (#80): each loads on first use, stays warm between turns,
 * and is let go once unused. Loading, running and releasing hold the model's lock, so none is freed in use.
 */
internal class LocalSpeechRuntime(private val store: LocalModelStore) {
    private class LoadedAsr(val modelId: String, val language: String, val recognizer: OfflineRecognizer)

    private val asrLock = Any()
    private val turnLock = Any()
    private val idle = IdleRelease("local-voice-idle", ::release)
    private var asr: LoadedAsr? = null
    private var turn: SmartTurnEngine? = null

    fun backendFor(spec: LocalModelSpec, language: String): LocalAsrBackend = object : LocalAsrBackend {
        override fun warmUp() {
            synchronized(asrLock) { recognizer(spec, language) }
            synchronized(turnLock) { smartTurn() }
            idle.touch()
        }

        override fun transcribe(samples: FloatArray): String = synchronized(asrLock) {
            val recognizer = recognizer(spec, language)
            val stream = recognizer.createStream()
            try {
                // Told the language, Qwen3-ASR does not guess it; sherpa-onnx 2.0.2 sometimes runs on past its end mark.
                if (spec.sttKind == LocalSttKind.Qwen3Asr) {
                    stream.setOption("language", Locale.forLanguageTag(language).getDisplayLanguage(Locale.ENGLISH))
                }
                stream.acceptWaveform(samples, TurnEndRules.MIC_SAMPLE_RATE)
                recognizer.decode(stream)
                recognizer.getResult(stream).text.substringBefore("<|endoftext|>").trim()
            } finally {
                stream.release()
                idle.touch()
            }
        }
    }

    /** The probability that [audio] ends a finished turn; null when Smart Turn is not here. */
    fun smartTurnProbability(audio: FloatArray): Float? = synchronized(turnLock) {
        val engine = smartTurn() ?: return@synchronized null
        idle.touch()
        engine.completeProbability(audio).takeIf { it in 0f..1f }
    }

    /** Frees [modelId] before its files are deleted. */
    fun releaseModel(modelId: String) {
        synchronized(asrLock) { if (asr?.modelId == modelId) releaseAsr() }
        if (modelId == LocalModelCatalog.SMART_TURN_ID) synchronized(turnLock) { releaseTurn() }
    }

    fun release() {
        synchronized(asrLock) { releaseAsr() }
        synchronized(turnLock) { releaseTurn() }
    }

    fun releaseSoon() = idle.releaseSoon()

    private fun recognizer(spec: LocalModelSpec, language: String): OfflineRecognizer {
        // Only SenseVoice is built for one language; the others hear whichever they are given.
        val built = if (spec.sttKind == LocalSttKind.SenseVoice) Locale.forLanguageTag(language).language else ""
        asr?.takeIf { it.modelId == spec.id && it.language == built }?.let { return it.recognizer }
        releaseAsr()
        val config = OfflineRecognizerConfig(modelConfig = modelConfig(spec, built))
        return OfflineRecognizer(assetManager = null, config = config).also { asr = LoadedAsr(spec.id, built, it) }
    }

    private fun modelConfig(spec: LocalModelSpec, language: String): OfflineModelConfig {
        fun path(index: Int) = store.fileOf(spec, spec.requiredFiles[index]).path
        return when (checkNotNull(spec.sttKind) { "${spec.name} does not recognize speech" }) {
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

    private fun smartTurn(): SmartTurnEngine? {
        turn?.let { return it }
        val spec = LocalModelCatalog.byId(LocalModelCatalog.SMART_TURN_ID)?.takeIf(store::isInstalled) ?: return null
        return runCatching { SmartTurnEngine(store.fileOf(spec, spec.requiredFiles.single()), threads = 2) }
            .onFailure { BackendLog.w(TAG, "Smart Turn did not load (${it.javaClass.simpleName})") }
            .getOrNull()?.also { turn = it }
    }

    private fun releaseAsr() { asr?.recognizer?.release(); asr = null }

    private fun releaseTurn() { turn?.close(); turn = null }

    private companion object {
        const val TAG = "Voice"
        const val THREADS = 4
    }
}
