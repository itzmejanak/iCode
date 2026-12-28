package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.LocalModelIntent
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelDownloadState
import dev.icode.mobile.domain.voice.LocalModelRole
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.LocalVoiceInventory
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Coordinates [LocalModelIntent] operations over [LocalModelStore], [LocalSpeechRuntime], and
 * [LocalTtsRuntime], publishing throttled [LocalVoiceInventory] snapshots (#80).
 */
internal class LocalModelManager(
    private val store: LocalModelStore,
    private val runtime: LocalSpeechRuntime,
    private val ttsRuntime: LocalTtsRuntime,
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val install: suspend (LocalModelSpec, (Float?, String) -> Unit) -> Unit = { spec, progress ->
        store.install(spec, progress)
    },
) {
    private val lock = Any()
    private var downloadJob: Job? = null
    private var downloadModelId: String? = null

    init {
        store.removeRetiredSttFiles()
    }

    fun refresh() = publish(downloading = null)

    fun handle(intent: LocalModelIntent) {
        when (intent) {
            is LocalModelIntent.Download -> startDownload(intent.modelId)
            LocalModelIntent.CancelDownload -> cancelDownload()
            is LocalModelIntent.Remove -> remove(intent.modelId)
            is LocalModelIntent.SelectTts -> selectTts(intent.modelId)
            LocalModelIntent.Refresh -> refresh()
        }
    }

    private fun startDownload(modelId: String) {
        val spec = LocalModelCatalog.byId(modelId) ?: return
        synchronized(lock) {
            val previousJob = downloadJob
            previousJob?.cancel()
            val baseInventory = store.inventory(downloading = null)
            var lastProgress: Float? = 0f
            var lastStatus = "Starting ${spec.name}…"
            var lastEmitNs = System.nanoTime()
            lateinit var job: Job
            job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    previousJob?.join()
                    install(spec) { progress, status ->
                        val nowNs = System.nanoTime()
                        val changed = status != lastStatus ||
                            (progress == null) != (lastProgress == null) ||
                            (progress != null && lastProgress != null && abs(progress - lastProgress!!) >= PROGRESS_STEP) ||
                            (nowNs - lastEmitNs) >= PROGRESS_INTERVAL_NS
                        if (changed) {
                            lastProgress = progress
                            lastStatus = status
                            lastEmitNs = nowNs
                            synchronized(lock) {
                                if (downloadJob === job) {
                                    publishSnapshot(baseInventory.copy(downloading = LocalModelDownloadState(modelId, progress, status)))
                                }
                            }
                        }
                    }
                    synchronized(lock) {
                        if (downloadJob === job) publish(downloading = null)
                    }
                } catch (stopped: CancellationException) {
                    synchronized(lock) {
                        if (downloadJob === job) publish(downloading = null)
                    }
                    throw stopped
                } catch (err: Exception) {
                    synchronized(lock) {
                        if (downloadJob === job) {
                            publish(LocalModelDownloadState(modelId, error = err.message ?: "Download failed"))
                        }
                    }
                } finally {
                    synchronized(lock) {
                        if (downloadJob === job) {
                            downloadJob = null
                            downloadModelId = null
                        }
                    }
                }
            }
            downloadJob = job
            downloadModelId = modelId
            publishSnapshot(baseInventory.copy(downloading = LocalModelDownloadState(modelId, progress = 0f, status = lastStatus)))
            job.start()
        }
    }

    private fun cancelDownload() {
        synchronized(lock) { downloadJob }?.cancel()
        publish(downloading = null)
    }

    private fun remove(modelId: String) {
        val toCancel = synchronized(lock) { downloadJob?.takeIf { downloadModelId == modelId } }
        toCancel?.cancel()
        scope.launch(ioDispatcher) {
            toCancel?.join()
            runtime.releaseModel(modelId)
            ttsRuntime.releaseModel(modelId)
            store.remove(modelId)
            publish(downloading = null)
        }
    }

    private fun selectTts(modelId: String) {
        val spec = LocalModelCatalog.byId(modelId)?.takeIf { it.role == LocalModelRole.Tts && store.isInstalled(it) } ?: return
        scope.launch(ioDispatcher) {
            store.setActiveTtsId(spec.id)
            ttsRuntime.releaseIfNot(spec.id)
            publish(downloading = null)
        }
    }

    private fun publish(downloading: LocalModelDownloadState?) = publishSnapshot(store.inventory(downloading))

    private fun publishSnapshot(inventory: LocalVoiceInventory) {
        stateHolder.update { it.copy(voice = it.voice.copy(localModels = inventory)) }
    }

    private companion object {
        const val PROGRESS_STEP = 0.01f
        const val PROGRESS_INTERVAL_NS = 250_000_000L
    }
}
