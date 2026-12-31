package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.LocalSttKind
import dev.icode.mobile.domain.voice.TinyAsrModels

/** One recognizer for one language, so [LocalSpeechEngine] and [LocalHearing] stay JVM-testable (#80). */
internal interface LocalAsrBackend {
    /**
     * What goes between the stretches of speech it hears one by one, cut at the pauses; null: it hears all
     * that was said at once. TinyASR now and then drops a whole sentence when it is given several.
     */
    val between: String? get() = null

    /** Loads what the first transcript needs, so it is ready by the time the user stops talking. */
    fun warmUp() = Unit

    fun transcribe(samples: FloatArray): String
}

/** A recognizer in memory, whichever engine runs it. */
internal interface LoadedRecognizer {
    fun transcribe(samples: FloatArray): String

    fun release()
}

/**
 * Owns the native recognizer and Smart Turn (#80): each loads on first use, stays warm between turns,
 * and is let go once unused. Loading, running and releasing hold the model's lock, so none is freed in use.
 * [vad] is Silero's file, which TinyASR loads with its model.
 */
internal class LocalSpeechRuntime(private val store: LocalModelStore, private val vad: () -> ByteArray) {
    private class LoadedAsr(val modelId: String, val language: String, val recognizer: LoadedRecognizer)

    private val asrLock = Any()
    private val turnLock = Any()
    private val idle = IdleRelease("local-voice-idle", ::release)
    private var asr: LoadedAsr? = null
    private var turn: SmartTurnEngine? = null

    fun backendFor(spec: LocalModelSpec, language: String): LocalAsrBackend = object : LocalAsrBackend {
        override val between = TinyAsrModels.between(language).takeIf { spec.sttKind == LocalSttKind.TinyAsr }

        override fun warmUp() {
            synchronized(asrLock) { recognizer(spec, language) }
            synchronized(turnLock) { smartTurn() }
            idle.touch()
        }

        override fun transcribe(samples: FloatArray): String = synchronized(asrLock) {
            try {
                recognizer(spec, language).transcribe(samples)
            } finally {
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

    private fun recognizer(spec: LocalModelSpec, language: String): LoadedRecognizer {
        // Parakeet hears whichever language it is given; the others are loaded or told for one.
        val built = if (spec.sttKind == LocalSttKind.ParakeetNeMo) "" else language
        asr?.takeIf { it.modelId == spec.id && it.language == built }?.let { return it.recognizer }
        releaseAsr()
        val loaded = when (spec.sttKind) {
            LocalSttKind.TinyAsr -> TinyAsr(store.fileOf(spec, spec.requiredFiles.single()), vad(), language)
            else -> SherpaAsr(spec, language, store)
        }
        asr = LoadedAsr(spec.id, built, loaded)
        return loaded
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
    }
}
