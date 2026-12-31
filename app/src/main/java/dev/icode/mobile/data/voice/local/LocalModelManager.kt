package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.LocalModelIntent
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelDownloadState
import dev.icode.mobile.domain.voice.LocalModelSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Downloads and removes the on-device voice models (#80), and publishes what is here. A model is downloaded
 * with everything it needs; one comes at a time, and what is asked for meanwhile has its turn after it.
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
    private class Download(val spec: LocalModelSpec, var state: LocalModelDownloadState) { var job: Job? = null }

    private val lock = Any()

    /** What was asked for and is not here, in that order: the one coming, those after it, and those that failed. */
    private val asked = LinkedHashMap<String, Download>()

    /** The download that ran last: the next one begins once it has let go of its files. */
    private var last: Job? = null

    fun start() {
        store.removeRetired()
        synchronized(lock) { publish() }
    }

    fun handle(intent: LocalModelIntent) {
        when (intent) {
            is LocalModelIntent.Download -> LocalModelCatalog.byId(intent.modelId)?.let(::download)
            is LocalModelIntent.CancelDownload -> cancel(intent.modelId)
            is LocalModelIntent.Remove -> remove(intent.modelId)
        }
    }

    private fun download(spec: LocalModelSpec) = synchronized(lock) {
        if (coming(spec.id)) return@synchronized
        // One that failed goes to the end: the user asked for it just now.
        asked.remove(spec.id)
        asked[spec.id] = Download(spec, LocalModelDownloadState(spec.id, waiting = true))
        next()
    }

    /** [modelId] is on its way, or has its turn later. */
    private fun coming(modelId: String): Boolean = asked[modelId]?.let { it.state.error == null } == true

    /** Lets the first that waits begin, unless one is coming, and shows how they all stand. */
    private fun next() {
        val now = asked.values.firstOrNull { it.state.running } ?: asked.values.firstOrNull { it.state.waiting }?.also(::begin)
        asked.values.filter { it.state.waiting }.forEach { it.state = it.state.copy(status = "After ${now?.spec?.label}") }
        publish()
    }

    private fun begin(mine: Download) {
        val before = last
        mine.state = LocalModelDownloadState(mine.spec.id, progress = 0f, status = "Starting…")
        mine.job = scope.launch(io) {
            before?.join()
            val failure = try {
                installParts(mine)
                null
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (failed: Exception) {
                failed.message ?: "Download failed"
            }
            synchronized(lock) {
                if (asked[mine.spec.id] !== mine) return@synchronized
                if (failure == null) asked.remove(mine.spec.id) else mine.state = LocalModelDownloadState(mine.spec.id, mine.state.progress, error = failure)
                next()
            }
        }
        last = mine.job
    }

    private suspend fun installParts(mine: Download) {
        val parts = LocalModelCatalog.partsOf(mine.spec).filterNot(store::isInstalled)
        val total = parts.sumOf { it.sizeMb }
        var before = 0
        parts.forEach { part ->
            install(part) { fraction, status ->
                // By whole percents: bytes come thousands of times faster than a row can change.
                val progress = fraction?.let { ((before + it * part.sizeMb) / total * 100).toInt() / 100f }
                show(mine, LocalModelDownloadState(mine.spec.id, progress, status, total))
            }
            before += part.sizeMb
        }
    }

    /** Only what is still asked for is shown: one that was cancelled has nothing more to say. */
    private fun show(mine: Download, state: LocalModelDownloadState) = synchronized(lock) {
        if (asked[mine.spec.id] !== mine || mine.state == state) return@synchronized
        mine.state = state
        publish()
    }

    /** [modelId] is not asked for any more; its job, when it had begun, which may still hold its files. */
    private fun cancel(modelId: String): Job? = synchronized(lock) {
        asked.remove(modelId)?.job.also {
            it?.cancel()
            next()
        }
    }

    private fun remove(modelId: String) {
        val running = cancel(modelId)
        scope.launch(io) {
            running?.join()
            delete(modelId)
            // As one step: a download that starts meanwhile finds Smart Turn here, or fetches it again.
            synchronized(lock) {
                // Smart Turn serves the recognizers alone: it goes with the last one here or on its way.
                if (LocalModelCatalog.sttModels().none { coming(it.id) || store.isInstalled(it) }) delete(LocalModelCatalog.SMART_TURN_ID)
                publish()
            }
        }
    }

    private fun delete(modelId: String) {
        speech.releaseModel(modelId)
        voices.releaseModel(modelId)
        store.remove(modelId)
    }

    private fun publish() =
        store.inventory(asked.values.map { it.state }).let { inventory -> stateHolder.update { it.copy(voice = it.voice.copy(localModels = inventory)) } }
}
