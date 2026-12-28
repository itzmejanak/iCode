package dev.icode.mobile.data.voice.local

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.LocalSttKind
import dev.icode.mobile.domain.voice.TurnEndRules
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Abstraction over `sherpa-onnx` online/offline recognizers so [LocalSpeechEngine] stays JVM-testable (#80). */
internal sealed interface LocalAsrBackend {
    val spec: LocalModelSpec

    interface StreamSession : AutoCloseable {
        fun accept(samples: FloatArray)
        fun decodeReady(): String
        fun finish(): String
    }

    interface Streaming : LocalAsrBackend {
        fun openStream(): StreamSession
    }

    interface Offline : LocalAsrBackend {
        fun transcribe(samples: FloatArray, language: String?): String
    }
}

/**
 * Process-scoped owner of native `sherpa-onnx` ASR, Silero VAD v6.2, and Smart Turn v3.2 sessions (#80).
 * Keeps loaded models warm across turns and frees them after [IDLE_EVICT_MS] of inactivity.
 */
internal class LocalSpeechRuntime(
    private val store: LocalModelStore,
    private val threads: Int = DEFAULT_THREADS,
) {
    private val asrLock = Any()
    private val turnLock = Any()
    private val idle = Executors.newSingleThreadScheduledExecutor { Thread(it, "local-voice-idle").apply { isDaemon = true } }
    private var evictTask: ScheduledFuture<*>? = null

    private var loadedAsrId: String? = null
    private var onlineRecognizer: OnlineRecognizer? = null
    private var offlineRecognizer: OfflineRecognizer? = null
    private var smartTurn: SmartTurnEngine? = null

    fun openVad(): SpeechActivityDetector {
        val spec = requireNotNull(LocalModelCatalog.byId(LocalModelCatalog.VAD_SILERO_ID))
        if (!store.isInstalled(spec)) return EnergyFallbackVad()
        return runCatching {
            SileroVadDetector.open(store.fileOf(spec, spec.requiredFiles.single()), isV5OrNewer = true)
        }.getOrElse { EnergyFallbackVad() }
    }

    fun backendFor(spec: LocalModelSpec): LocalAsrBackend {
        require(store.isInstalled(spec)) { "${spec.name} is not downloaded" }
        touchIdle()
        return if (spec.sttKind == LocalSttKind.StreamingZipformer) {
            StreamingBackend(spec, ::ensureOnline)
        } else {
            OfflineBackend(spec, ::ensureOffline)
        }
    }

    fun warmUp(spec: LocalModelSpec) {
        if (!store.isInstalled(spec)) return
        if (spec.sttKind == LocalSttKind.StreamingZipformer) {
            ensureOnline(spec)
        } else {
            ensureOffline(spec)
        }
        ensureSmartTurn()
        touchIdle()
    }

    fun smartTurnProbability(audio: FloatArray): Float? = synchronized(turnLock) {
        val engine = ensureSmartTurn() ?: return@synchronized null
        touchIdle()
        runCatching { engine.completeProbability(audio) }.getOrNull()?.takeIf { it in 0f..1f }
    }

    fun release(wait: Boolean = false) {
        val clear = {
            synchronized(idle) {
                evictTask?.cancel(false)
                evictTask = null
            }
            synchronized(asrLock) {
                onlineRecognizer?.release(); onlineRecognizer = null
                offlineRecognizer?.release(); offlineRecognizer = null
                loadedAsrId = null
            }
            synchronized(turnLock) {
                smartTurn?.close(); smartTurn = null
            }
        }
        if (wait) clear() else thread(name = "local-voice-release", isDaemon = true) { clear() }
    }

    private fun ensureOnline(spec: LocalModelSpec): OnlineRecognizer = synchronized(asrLock) {
        if (loadedAsrId == spec.id && onlineRecognizer != null) return@synchronized onlineRecognizer!!
        releaseAsrLocked()
        val dir = store.modelDir(spec)
        val created = OnlineRecognizer(
            assetManager = null,
            config = OnlineRecognizerConfig(
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = File(dir, spec.requiredFiles[0]).path,
                        decoder = File(dir, spec.requiredFiles[1]).path,
                        joiner = File(dir, spec.requiredFiles[2]).path,
                    ),
                    tokens = File(dir, spec.requiredFiles[3]).path,
                    numThreads = threads,
                ),
                enableEndpoint = false,
            ),
        )
        onlineRecognizer = created
        loadedAsrId = spec.id
        created
    }

    private fun ensureOffline(spec: LocalModelSpec): OfflineRecognizer = synchronized(asrLock) {
        if (loadedAsrId == spec.id && offlineRecognizer != null) return@synchronized offlineRecognizer!!
        releaseAsrLocked()
        val dir = store.modelDir(spec)
        val modelConfig = when (spec.sttKind) {
            LocalSttKind.SenseVoice -> OfflineModelConfig(
                senseVoice = OfflineSenseVoiceModelConfig(
                    model = File(dir, spec.requiredFiles[0]).path,
                    useInverseTextNormalization = true,
                ),
                tokens = File(dir, spec.requiredFiles[1]).path,
                numThreads = threads,
            )
            LocalSttKind.Qwen3Asr -> OfflineModelConfig(
                qwen3Asr = OfflineQwen3AsrModelConfig(
                    convFrontend = File(dir, spec.requiredFiles[0]).path,
                    encoder = File(dir, spec.requiredFiles[1]).path,
                    decoder = File(dir, spec.requiredFiles[2]).path,
                    tokenizer = File(dir, "tokenizer").path,
                    maxTotalLen = 2048,
                    maxNewTokens = 512,
                ),
                numThreads = threads,
            )
            LocalSttKind.ParakeetNeMo -> OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = File(dir, spec.requiredFiles[0]).path,
                    decoder = File(dir, spec.requiredFiles[1]).path,
                    joiner = File(dir, spec.requiredFiles[2]).path,
                ),
                tokens = File(dir, spec.requiredFiles[3]).path,
                modelType = "nemo_transducer",
                numThreads = threads,
            )
            else -> error("Unsupported offline STT kind: ${spec.sttKind}")
        }
        val created = OfflineRecognizer(assetManager = null, config = OfflineRecognizerConfig(modelConfig = modelConfig))
        offlineRecognizer = created
        loadedAsrId = spec.id
        created
    }

    private fun ensureSmartTurn(): SmartTurnEngine? = synchronized(turnLock) {
        smartTurn?.let { return@synchronized it }
        val spec = requireNotNull(LocalModelCatalog.byId(LocalModelCatalog.SMART_TURN_ID))
        if (!store.isInstalled(spec)) return@synchronized null
        val file = store.fileOf(spec, spec.requiredFiles.single())
        runCatching { SmartTurnEngine(file, threads = 2) }.getOrNull()?.also { smartTurn = it }
    }

    private fun releaseAsrLocked() {
        onlineRecognizer?.release(); onlineRecognizer = null
        offlineRecognizer?.release(); offlineRecognizer = null
        loadedAsrId = null
    }

    private fun touchIdle() = synchronized(idle) {
        evictTask?.cancel(false)
        evictTask = idle.schedule({ release(wait = true) }, IDLE_EVICT_MS, TimeUnit.MILLISECONDS)
    }

    private inner class StreamingBackend(
        override val spec: LocalModelSpec,
        private val recognizerProvider: (LocalModelSpec) -> OnlineRecognizer,
    ) : LocalAsrBackend.Streaming {
        override fun openStream(): LocalAsrBackend.StreamSession {
            val rec = recognizerProvider(spec)
            val stream = rec.createStream()
            return object : LocalAsrBackend.StreamSession {
                override fun accept(samples: FloatArray) = synchronized(asrLock) {
                    stream.acceptWaveform(samples, TurnEndRules.MIC_SAMPLE_RATE)
                    touchIdle()
                }

                override fun decodeReady(): String = synchronized(asrLock) {
                    while (rec.isReady(stream)) rec.decode(stream)
                    rec.getResult(stream).text.trim()
                }

                override fun finish(): String = synchronized(asrLock) {
                    stream.acceptWaveform(FloatArray(TurnEndRules.MIC_SAMPLE_RATE / 2), TurnEndRules.MIC_SAMPLE_RATE)
                    stream.inputFinished()
                    while (rec.isReady(stream)) rec.decode(stream)
                    rec.getResult(stream).text.trim()
                }

                override fun close() = synchronized(asrLock) {
                    stream.release()
                }
            }
        }
    }

    private inner class OfflineBackend(
        override val spec: LocalModelSpec,
        private val recognizerProvider: (LocalModelSpec) -> OfflineRecognizer,
    ) : LocalAsrBackend.Offline {
        override fun transcribe(samples: FloatArray, language: String?): String = synchronized(asrLock) {
            val rec = recognizerProvider(spec)
            val stream = rec.createStream()
            try {
                if (spec.sttKind == LocalSttKind.Qwen3Asr && !language.isNullOrBlank()) {
                    val name = Locale.forLanguageTag(language).getDisplayLanguage(Locale.ENGLISH).ifBlank { "English" }
                    stream.setOption("language", name)
                }
                stream.acceptWaveform(samples, TurnEndRules.MIC_SAMPLE_RATE)
                rec.decode(stream)
                touchIdle()
                rec.getResult(stream).text.substringBefore("<|endoftext|>").trim()
            } finally {
                stream.release()
            }
        }
    }

    companion object {
        const val DEFAULT_THREADS = 4
        private const val IDLE_EVICT_MS = 3 * 60_000L
    }
}
