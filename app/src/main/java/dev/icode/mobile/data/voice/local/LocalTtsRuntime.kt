package dev.icode.mobile.data.voice.local

import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.LocalTtsKind

/** One on-device voice, behind `sherpa-onnx`, so [LocalSynthesis] stays JVM-testable (#80). */
internal interface LocalTtsBackend {
    val sampleRate: Int
    val numSpeakers: Int

    /** Speaks [text], handing its audio to [onChunk] as it is made, until that returns false. */
    fun synthesize(text: String, speakerId: Int, speed: Float, onChunk: (FloatArray) -> Boolean)
}

/**
 * Owns the native voice (#80): loaded on first use, kept warm between sentences, and let go once
 * unused. A sentence that comes after that loads it again — a long task's answer is never skipped.
 */
internal class LocalTtsRuntime(private val store: LocalModelStore) {
    private class LoadedTts(val modelId: String, val tts: OfflineTts)

    private val lock = Any()
    private val idle = IdleRelease("local-tts-idle", ::release)
    private var loaded: LoadedTts? = null

    fun backendFor(spec: LocalModelSpec): LocalTtsBackend = synchronized(lock) {
        val voice = voice(spec)
        idle.touch()
        object : LocalTtsBackend {
            override val sampleRate = voice.sampleRate()
            override val numSpeakers = voice.numSpeakers().coerceAtLeast(1)

            override fun synthesize(text: String, speakerId: Int, speed: Float, onChunk: (FloatArray) -> Boolean) = synchronized(lock) {
                voice(spec).generateWithCallback(text, speakerId, speed, ChunkCallback(onChunk))
                idle.touch()
            }
        }
    }

    /** Frees [modelId] before its files are deleted. */
    fun releaseModel(modelId: String) = synchronized(lock) { if (loaded?.modelId == modelId) release() }

    fun release() = synchronized(lock) {
        loaded?.tts?.release()
        loaded = null
    }

    fun releaseSoon() = idle.releaseSoon()

    private fun voice(spec: LocalModelSpec): OfflineTts {
        loaded?.takeIf { it.modelId == spec.id }?.let { return it.tts }
        check(store.isInstalled(spec)) { "${spec.name} is no longer downloaded" }
        release()
        return OfflineTts(assetManager = null, config = config(spec)).also { loaded = LoadedTts(spec.id, it) }
    }

    private fun config(spec: LocalModelSpec): OfflineTtsConfig {
        fun path(name: String) = store.fileOf(spec, name).path
        val lexicons = spec.requiredFiles.filter { it.startsWith("lexicon") }.joinToString(",", transform = ::path)
        val model = when (checkNotNull(spec.ttsKind) { "${spec.name} does not speak" }) {
            LocalTtsKind.Kokoro -> OfflineTtsModelConfig(
                kokoro = OfflineTtsKokoroModelConfig(
                    model = path(spec.requiredFiles[0]), voices = path("voices.bin"), tokens = path("tokens.txt"), dataDir = "", lexicon = lexicons,
                ),
                numThreads = THREADS,
            )
            LocalTtsKind.PiperVits -> OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(model = path(spec.requiredFiles[0]), lexicon = lexicons, tokens = path("tokens.txt"), dataDir = ""),
                numThreads = THREADS,
            )
        }
        // How Chinese numbers, dates and phone numbers are read, where the model comes with them.
        val rules = CHINESE_RULES.map { store.fileOf(spec, it) }.filter { it.isFile }.joinToString(",") { it.path }
        return OfflineTtsConfig(model = model, ruleFsts = rules, maxNumSentences = 1)
    }

    /** A class, not a lambda: `sherpa-onnx` looks its `invoke([F)Ljava/lang/Integer;` up by name. */
    private class ChunkCallback(private val onChunk: (FloatArray) -> Boolean) : (FloatArray) -> Int {
        override fun invoke(samples: FloatArray): Int = if (onChunk(samples)) 1 else 0
    }

    private companion object {
        const val THREADS = 4
        val CHINESE_RULES = listOf("phone-zh.fst", "date-zh.fst", "number-zh.fst")
    }
}
