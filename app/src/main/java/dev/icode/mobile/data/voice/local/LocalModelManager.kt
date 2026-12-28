package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.LocalModelIntent
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelDownloadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Coordinates [LocalModelIntent] operations over [LocalModelStore] and [LocalSpeechRuntime],
 * publishing updated [dev.icode.mobile.domain.voice.LocalVoiceInventory] snapshots (#80).
 */
internal class LocalModelManager(
    private val store: LocalModelStore,
    private val runtime: LocalSpeechRuntime,
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
) {
    private val lock = Any()
    private var downloadJob: Job? = null

    fun refresh() = publish(downloading = null)

    fun handle(intent: LocalModelIntent) {
        when (intent) {
            is LocalModelIntent.Download -> startDownload(intent.modelId)
            LocalModelIntent.CancelDownload -> cancelDownload()
            is LocalModelIntent.Remove -> remove(intent.modelId)
            is LocalModelIntent.SelectStt -> selectStt(intent.modelId)
            LocalModelIntent.Refresh -> refresh()
        }
    }

    private fun startDownload(modelId: String) {
        val spec = LocalModelCatalog.byId(modelId) ?: return
        synchronized(lock) {
            downloadJob?.cancel()
            publish(LocalModelDownloadState(modelId, progress = 0f, status = "Starting ${spec.name}…"))
            downloadJob = scope.launch {
                try {
                    store.install(spec) { progress, status ->
                        publish(LocalModelDownloadState(modelId, progress = progress, status = status))
                    }
                    publish(downloading = null)
                } catch (stopped: CancellationException) {
                    publish(downloading = null)
                    throw stopped
                } catch (err: Exception) {
                    publish(LocalModelDownloadState(modelId, error = err.message ?: "Download failed"))
                } finally {
                    synchronized(lock) { downloadJob = null }
                }
            }
        }
    }

    private fun cancelDownload() {
        synchronized(lock) {
            downloadJob?.cancel()
            downloadJob = null
        }
        publish(downloading = null)
    }

    private fun remove(modelId: String) {
        runtime.release(wait = false)
        store.remove(modelId)
        publish(downloading = null)
    }

    private fun selectStt(modelId: String) {
        if (LocalModelCatalog.byId(modelId) == null) return
        runtime.release(wait = false)
        store.setActiveSttId(modelId)
        publish(downloading = null)
    }

    private fun publish(downloading: LocalModelDownloadState?) {
        val inventory = store.inventory(downloading)
        stateHolder.update { it.copy(voice = it.voice.copy(localModels = inventory)) }
    }
}
