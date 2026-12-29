package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.LocalModelIntent
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelDownloadState
import dev.icode.mobile.domain.voice.LocalModelSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Downloads and removes the on-device voice models (#80), and publishes what is here. A model
 * is downloaded with everything it needs; one download runs at a time, and a new one takes its place.
 */
internal class LocalModelManager(
    private val store: LocalModelStore,
    private val speech: LocalSpeechRuntime,
    private val voices: LocalTtsRuntime,
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val install: suspend (LocalModelSpec, (Float?, String) -> Unit) -> Unit = store::install,
) {
    private class Download(val modelId: String) { var job: Job? = null }

    private val lock = Any()
    private var current: Download? = null

    fun start() {
        store.removeRetired()
        publish(null)
    }

    fun handle(intent: LocalModelIntent) {
        when (intent) {
            is LocalModelIntent.Download -> LocalModelCatalog.byId(intent.modelId)?.let(::download)
            LocalModelIntent.CancelDownload -> cancel()
            is LocalModelIntent.Remove -> remove(intent.modelId)
        }
    }

    private fun download(spec: LocalModelSpec) = synchronized(lock) {
        val previous = current?.job?.also { it.cancel() }
        val mine = Download(spec.id)
        current = mine
        /** Shown only while this download is the current one: a replaced one has nothing more to say. */
        fun show(state: LocalModelDownloadState?) = synchronized(lock) { if (current === mine) publish(state) }
        show(LocalModelDownloadState(spec.id, progress = 0f, status = "Starting ${spec.name}…"))
        mine.job = scope.launch(io, CoroutineStart.LAZY) {
            previous?.join()
            val left = try {
                installParts(spec, ::show)
                null
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (failed: Exception) {
                LocalModelDownloadState(spec.id, error = failed.message ?: "Download failed")
            }
            show(left)
        }.also { it.start() }
    }

    private suspend fun installParts(spec: LocalModelSpec, show: (LocalModelDownloadState?) -> Unit) {
        val parts = LocalModelCatalog.partsOf(spec).filterNot(store::isInstalled)
        val total = parts.sumOf { it.sizeMb }
        var before = 0
        parts.forEach { part ->
            var shown: LocalModelDownloadState? = null
            install(part) { fraction, status ->
                // By whole percents: bytes come thousands of times faster than a card can change.
                val progress = fraction?.let { ((before + it * part.sizeMb) / total * 100).toInt() / 100f }
                val next = LocalModelDownloadState(spec.id, progress, status, total)
                if (next != shown) show(next.also { shown = it })
            }
            before += part.sizeMb
        }
    }

    private fun cancel() = synchronized(lock) {
        current?.job?.cancel()
        current = null
        publish(null)
    }

    private fun remove(modelId: String) {
        val running = synchronized(lock) { current?.takeIf { it.modelId == modelId }?.job }
        if (running != null) cancel()
        scope.launch(io) {
            running?.join()
            delete(modelId)
            // As one step: a download that starts meanwhile finds Smart Turn here, or fetches it again.
            synchronized(lock) {
                // Smart Turn serves the recognizers alone: it goes with the last one here or on its way.
                val coming = current?.takeIf { it.job?.isActive == true }?.modelId
                if (LocalModelCatalog.sttModels().none { it.id == coming || store.isInstalled(it) }) delete(LocalModelCatalog.SMART_TURN_ID)
                publish(stateHolder.current.voice.localModels.downloading)
            }
        }
    }

    private fun delete(modelId: String) {
        speech.releaseModel(modelId)
        voices.releaseModel(modelId)
        store.remove(modelId)
    }

    private fun publish(downloading: LocalModelDownloadState?) =
        store.inventory(downloading).let { inventory -> stateHolder.update { it.copy(voice = it.voice.copy(localModels = inventory)) } }
}
