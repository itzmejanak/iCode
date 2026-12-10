package dev.icode.mobile.data.runtime

import dev.icode.mobile.domain.AptProgress
import dev.icode.mobile.domain.RuntimeToolWork
import java.io.File
import java.io.FileOutputStream
import java.util.ArrayDeque
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The runtime tools' run in hand, one at a time ([RuntimePackageInstaller]): what the page, a button
 * waiting on it, Downloads and its notification see ([work]), and how Cancel reaches it — only while
 * the step in hand leaves nothing half done. Streams live output to [logFile] inside the runtime's
 * `/tmp` so opening the run in Terminal follows the exact same live session.
 */
internal class ToolRuns(private val logFile: File? = null) {
    private val mutableWork = MutableStateFlow<RuntimeToolWork?>(null)
    /** The run in hand, or the page's last failure until it is dismissed. */
    val work: StateFlow<RuntimeToolWork?> = mutableWork.asStateFlow()

    /** What is in hand, while stopping it leaves nothing half done. */
    @Volatile private var stoppable: Job? = null
    @Volatile var stopRequested = false
        private set

    fun begin(work: RuntimeToolWork): ToolRun {
        stopRequested = false
        resetLog("$ icode-tools ${work.action.name.lowercase()} (${work.tools.joinToString { it.name }})\n")
        mutableWork.value = work
        return ToolRun(work)
    }

    /** [run] has ended: gone, or kept with its [failure] for the page to show. */
    fun end(run: ToolRun, failure: String?) {
        stoppable = null
        appendLog(if (failure != null) "\nError: $failure\n" else "\n✓ Completed\n")
        mutableWork.value = failure?.let { run.work.copy(failure = it) }
    }

    /** Stops the run in hand while its step allows it. */
    fun cancel() {
        if (mutableWork.value?.cancellable != true) return
        stopRequested = true
        stoppable?.cancel()
    }

    /** The page has shown a kept failure: it goes. */
    fun dismiss() {
        if (mutableWork.value?.failure != null) mutableWork.value = null
    }

    private fun resetLog(header: String) {
        val file = logFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(header, Charsets.UTF_8)
        }
    }

    private fun appendLog(text: String) {
        val file = logFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            FileOutputStream(file, true).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        }
    }

    /** One published run: its progress and the last lines apt or a setup printed, as they come. */
    inner class ToolRun(var work: RuntimeToolWork) {
        val output = ArrayDeque<String>()
        val names: String get() = work.tools.joinToString { it.name }

        var progress: AptProgress
            get() = work.progress
            set(value) = publish(work.copy(progress = value))

        fun publish(next: RuntimeToolWork) {
            work = next
            mutableWork.value = next
        }

        /** A line printed: kept for the Terminal Output Sheet and streamed to [logFile]. */
        fun printed(line: String, progressed: (RuntimeToolWork) -> RuntimeToolWork = { it }) {
            if (line.isBlank()) return
            val trimmed = line.trim()
            if (output.size == MAX_OUTPUT_LINES) output.removeFirst()
            output.addLast(trimmed)
            appendLog("$trimmed\n")
            publish(progressed(work).copy(log = output.toList()))
        }

        /** Runs [body]; Cancel stops it when [stoppable] and the step in hand says it may. */
        suspend fun <T> stoppably(stoppable: Boolean, body: suspend () -> T): T = coroutineScope {
            val running = async { body() }
            this@ToolRuns.stoppable = running.takeIf { stoppable }
            if (stoppable && stopRequested) running.cancel()
            running.await()
        }
    }

    companion object {
        const val OUTPUT_KEY = "runtime-tools"
        const val GUEST_LOG_PATH = "/tmp/icode/tools.log"
        private const val MAX_OUTPUT_LINES = 120
    }
}
