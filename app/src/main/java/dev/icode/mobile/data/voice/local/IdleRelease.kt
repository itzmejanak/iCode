package dev.icode.mobile.data.voice.local

import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Runs [release] once a native model has gone unused for [IDLE_MILLIS]: loaded, one holds hundreds of megabytes. */
internal class IdleRelease(name: String, private val release: () -> Unit) {
    private val executor = Executors.newSingleThreadScheduledExecutor { Thread(it, name).apply { isDaemon = true } }
    private var task: ScheduledFuture<*>? = null

    /** The model was used now. */
    @Synchronized
    fun touch() {
        task?.cancel(false)
        task = executor.schedule(release, IDLE_MILLIS, TimeUnit.MILLISECONDS)
    }

    /** Releases now, off the caller's thread: a run in progress is waited for. */
    fun releaseSoon() = executor.execute(release)

    private companion object {
        const val IDLE_MILLIS = 3 * 60_000L
    }
}
