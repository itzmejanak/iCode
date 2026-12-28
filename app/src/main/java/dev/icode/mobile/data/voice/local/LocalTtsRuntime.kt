package dev.icode.mobile.data.voice.local

import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.LocalTtsKind
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Abstraction over `sherpa-onnx` [OfflineTts] so [LocalVoiceEngine] stays JVM-testable (#80). */
internal interface LocalTtsBackend {
    val spec: LocalModelSpec
    val sampleRate: Int
    val numSpeakers: Int
    fun synthesize(text: String, speakerId: Int, speed: Float, onChunk: (FloatArray) -> Boolean)
}

/**
 * Process-scoped owner of native `sherpa-onnx` [OfflineTts] engines (Kokoro-82M INT8, Piper VITS INT8).
 * Generation-guarded against queued async releases, with idle eviction after [IDLE_EVICT_MS] (#80).
 */
internal class LocalTtsRuntime(
    private val store: LocalModelStore,
    private val threads: Int = DEFAULT_THREADS,
) {
    private val ttsLock = Any()
    private val idle = Executors.newSingleThreadScheduledExecutor { Thread(it, "local-tts-idle").apply { isDaemon = true } }
    private var evictTask: ScheduledFuture<*>? = null

    private var ttsGeneration = 0L
    private var loadedTtsId: String? = null
    private var engine: OfflineTts? = null

    fun backendFor(spec: LocalModelSpec): LocalTtsBackend {
        require(store.isInstalled(spec)) { "${spec.name} is not downloaded" }
        val snapshot = synchronized(ttsLock) {
            val loaded = ensureTts(spec)
            TtsSnapshot(loaded, ttsGeneration, loaded.sampleRate(), loaded.numSpeakers().coerceAtLeast(1))
        }
        val loaded = snapshot.engine
        val gen = snapshot.generation
        touchIdle()
        return object : LocalTtsBackend {
            override val spec: LocalModelSpec = spec
            override val sampleRate: Int = snapshot.sampleRate
            override val numSpeakers: Int = snapshot.numSpeakers

            override fun synthesize(text: String, speakerId: Int, speed: Float, onChunk: (FloatArray) -> Boolean) {
                synchronized(ttsLock) {
                    if (ttsGeneration != gen || engine !== loaded) return
                    val sid = speakerId.coerceIn(0, (numSpeakers - 1).coerceAtLeast(0))
                    val safeSpeed = speed.coerceIn(0.5f, 2.0f)
                    touchIdle()
                    loaded.generateWithCallback(text = text, sid = sid, speed = safeSpeed, callback = NativeTtsCallback(onChunk))
                    touchIdle()
                }
            }
        }
    }

    /** Synchronously releases the native TTS engine if it matches [modelId]. */
    fun releaseModel(modelId: String) = synchronized(ttsLock) {
        if (loadedTtsId == modelId) releaseLocked()
    }

    /** Synchronously releases any loaded TTS engine other than [keepModelId]. */
    fun releaseIfNot(keepModelId: String) = synchronized(ttsLock) {
        if (loadedTtsId != null && loadedTtsId != keepModelId) releaseLocked()
    }

    fun release(wait: Boolean = false) {
        if (wait) {
            synchronized(idle) { evictTask?.cancel(false); evictTask = null }
            synchronized(ttsLock) { releaseLocked() }
            return
        }
        val targetGen = synchronized(ttsLock) { ttsGeneration }
        thread(name = "local-tts-release", isDaemon = true) {
            synchronized(ttsLock) { if (ttsGeneration == targetGen) releaseLocked() }
        }
    }

    private fun ensureTts(spec: LocalModelSpec): OfflineTts = synchronized(ttsLock) {
        if (loadedTtsId == spec.id && engine != null) return@synchronized engine!!
        releaseLocked()
        val dir = store.modelDir(spec)
        val config = when (spec.ttsKind) {
            LocalTtsKind.Kokoro -> kokoroConfig(spec, dir)
            LocalTtsKind.PiperVits -> piperConfig(spec, dir)
            null -> error("Model ${spec.id} is not a TTS model")
        }
        val created = OfflineTts(assetManager = null, config = config)
        engine = created
        loadedTtsId = spec.id
        ttsGeneration++
        created
    }

    private fun kokoroConfig(spec: LocalModelSpec, dir: File): OfflineTtsConfig {
        val lexicon = if (spec.id == LocalModelCatalog.KOKORO_MULTI_TTS) {
            listOf("lexicon-us-en.txt", "lexicon-zh.txt")
                .map { File(dir, it) }.filter(File::isFile).joinToString(",") { it.path }
        } else {
            File(dir, "lexicon-en-us.txt").path
        }
        val ruleFsts = if (spec.id == LocalModelCatalog.KOKORO_MULTI_TTS) {
            listOf("phone-zh.fst", "date-zh.fst", "number-zh.fst")
                .map { File(dir, it) }.filter(File::isFile).joinToString(",") { it.path }
        } else ""
        return OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                kokoro = OfflineTtsKokoroModelConfig(
                    model = File(dir, spec.requiredFiles[0]).path,
                    voices = File(dir, spec.requiredFiles[1]).path,
                    tokens = File(dir, spec.requiredFiles[2]).path,
                    dataDir = "",
                    lexicon = lexicon,
                ),
                numThreads = threads,
                debug = false,
                provider = "cpu",
            ),
            ruleFsts = ruleFsts,
            maxNumSentences = 1,
        )
    }

    private fun piperConfig(spec: LocalModelSpec, dir: File): OfflineTtsConfig = OfflineTtsConfig(
        model = OfflineTtsModelConfig(
            vits = OfflineTtsVitsModelConfig(
                model = File(dir, spec.requiredFiles[0]).path,
                lexicon = File(dir, "lexicon-en-us.txt").path,
                tokens = File(dir, "tokens.txt").path,
                dataDir = "",
            ),
            numThreads = threads,
            debug = false,
            provider = "cpu",
        ),
        maxNumSentences = 1,
    )

    private fun releaseLocked() {
        engine?.release()
        engine = null
        loadedTtsId = null
        ttsGeneration++
    }

    private fun touchIdle() = synchronized(idle) {
        evictTask?.cancel(false)
        evictTask = idle.schedule({ release(wait = true) }, IDLE_EVICT_MS, TimeUnit.MILLISECONDS)
    }

    /** Explicit class (not an invokedynamic lambda) for stable `sherpa-onnx` JNI callbacks under R8. */
    private class NativeTtsCallback(private val onChunk: (FloatArray) -> Boolean) : (FloatArray) -> Int {
        override fun invoke(samples: FloatArray): Int = if (onChunk(samples)) 1 else 0
    }

    private data class TtsSnapshot(
        val engine: OfflineTts,
        val generation: Long,
        val sampleRate: Int,
        val numSpeakers: Int,
    )

    companion object {
        const val DEFAULT_THREADS = 4
        private const val IDLE_EVICT_MS = 3 * 60_000L
    }
}
