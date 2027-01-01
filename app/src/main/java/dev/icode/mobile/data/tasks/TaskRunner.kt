package dev.icode.mobile.data.tasks

import dev.icode.mobile.domain.TaskEnd
import dev.icode.mobile.domain.files.ItemInUse
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.WorkTask
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.notices.Notice
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/**
 * Runs the user's long operations (docs/runtime-and-terminal.md): each on its
 * own job, outside the mutation lock, so opening, saving and Git do not wait
 * behind a large delete. A task claims the paths it works on until it ends;
 * its result is applied under the lock. Progress reaches the snapshot a few
 * times a second, however fast the work goes, and a task shows only once it
 * has run [QUIET_MILLIS].
 */
internal class TaskRunner(
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val ids = AtomicLong(0)
    private val jobs = ConcurrentHashMap<Long, Job>()

    /** What a task's work reports as it goes. */
    inner class Progress internal constructor(private val id: Long) {
        @Volatile private var publishedAt = 0L
        @Volatile private var total: Long? = null
        @Volatile private var done = 0L

        /** Counting is over: [items] is what the work will touch. */
        fun counted(items: Long) {
            total = items
            publish(current = null, force = true)
        }

        /** [relative] was done; stops the work here if the task was cancelled. */
        fun item(relative: String) {
            if (jobs[id]?.isActive == false) throw CancellationException("Cancelled")
            done++
            publish(relative, force = false)
        }

        /** Between items, what the work is doing: "Restoring Git's executables and links". */
        fun stage(text: String) = publish(text, force = true)

        private fun publish(current: String?, force: Boolean) {
            val now = clock()
            if (!force && now - publishedAt < PUBLISH_INTERVAL_MILLIS) return
            publishedAt = now
            val reached = done
            val of = total
            update(id) { it.copy(currentItem = current ?: it.currentItem, done = reached, total = of) }
        }
    }

    /** The running task holding [location], or a folder above or below it. */
    fun claimedBy(location: String): WorkTask? = stateHolder.current.tasks.firstOrNull { it.holds(location) }

    /** Why [location] must wait: a running task holds it, or a folder above or below it. Null when nothing does. */
    fun waitReason(location: String): String? = claimedBy(location)?.let { ItemInUse.of(it).sentence }

    /**
     * Starts [work] as a task over [paths], and applies [finished] under the
     * mutation lock when it ends — with null, the cancellation, or the failure.
     * A failure is told as [failed], the error's own words its output, and stays
     * in its line, as those words or [failed]'s title, until put away. [shown] gives its line its words,
     * [ends] what the line says once it is done: none, it goes at once.
     */
    fun start(
        title: String,
        subject: String,
        paths: List<String>,
        cancellable: Boolean,
        failed: Notice,
        work: suspend (Progress) -> Unit,
        finished: suspend (Throwable?) -> Unit,
        shown: (WorkTask) -> WorkTask = { it },
        ends: () -> TaskEnd? = { null },
    ): Long {
        val id = ids.incrementAndGet()
        var thrown: Throwable? = null
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            try {
                work(Progress(id))
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                thrown = error
            }
        }
        // However it ends — done, failed, or cancelled before its body ever ran — it is settled.
        job.invokeOnCompletion { cause -> settle(id, thrown ?: cause, failed, finished, ends) }
        // Registered before the task can be seen, so a Cancel on its first frame reaches it.
        jobs[id] = job
        val task = shown(WorkTask(id, title, subject, cancellable = cancellable, quiet = true, paths = paths))
        // What ended before has been seen, and a Retry takes the place of what stopped.
        stateHolder.update { state -> state.copy(tasks = state.tasks.filterNot { it.ended != null || (it.failure != null && it.again != null && it.again == task.again) } + task) }
        job.start()
        // Still running a moment later: now its sheet and notification show.
        scope.launch {
            delay(QUIET_MILLIS)
            update(id) { it.copy(quiet = false) }
        }
        return id
    }

    /** Frees [id]'s paths and says how it ended; its result is applied under the mutation lock. */
    private fun settle(id: Long, outcome: Throwable?, failed: Notice, finished: suspend (Throwable?) -> Unit, ends: () -> TaskEnd?) {
        jobs.remove(id)
        val told = when (outcome) {
            null, is CancellationException -> {
                val end = if (outcome == null) ends() else null
                if (end != null) update(id) { it.copy(ended = end, quiet = false) }
                else stateHolder.update { state -> state.copy(tasks = state.tasks.filterNot { it.id == id }) }
                null
            }
            else -> {
                val reason = stateHolder.failureText("tasks", failed.title, outcome)
                update(id) { it.copy(failure = reason, quiet = false) }
                failed.copy(output = reason.takeIf { it != failed.title })
            }
        }
        scope.launch(NonCancellable) {
            told?.let { stateHolder.tell(it) }
            stateHolder.mutations.withLock { finished(outcome) }
        }
    }

    fun handle(intent: ICodeIntent.TaskIntent) {
        when (intent) {
            is ICodeIntent.CancelTask ->
                if (stateHolder.current.tasks.any { it.id == intent.id && it.cancellable }) jobs[intent.id]?.cancel()
            is ICodeIntent.DismissTask -> stateHolder.update { state ->
                state.copy(tasks = state.tasks.filterNot { it.id == intent.id && (it.failure != null || it.ended != null) })
            }
        }
    }

    private fun update(id: Long, change: (WorkTask) -> WorkTask) = stateHolder.update { state ->
        state.copy(tasks = state.tasks.map { if (it.id == id) change(it) else it })
    }

    private companion object {
        /** A few updates a second: fast enough to move, slow enough not to flood the screen. */
        const val PUBLISH_INTERVAL_MILLIS = 150L

        /** What ends sooner never shows a sheet: a rename, a move to Trash, a small copy. */
        const val QUIET_MILLIS = 500L
    }
}
