package dev.icode.mobile.data.web

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Real-time foreground sync coordinator for website releases, notices, manifest, and app config.
 * Triggers immediately on startup, debounces rapid resume hops, ticks while visible, catches up
 * on offline-to-online transitions, and stops ticking the moment the app leaves the foreground.
 */
internal class WebLiveSync(
    private val scope: CoroutineScope,
    private val syncAction: suspend () -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
    private val foregroundDebounceMs: Long = FOREGROUND_DEBOUNCE_MS,
    private val liveIntervalMs: Long = LIVE_CHECK_INTERVAL_MS,
    private val reconnectDebounceMs: Long = RECONNECT_DEBOUNCE_MS,
) {
    private val syncing = AtomicBoolean(false)
    private val connectivityRegistered = AtomicBoolean(false)
    @Volatile private var foreground = false
    @Volatile private var lastSyncAt = 0L
    @Volatile private var lastSyncFailed = false
    @Volatile private var wasOffline = false
    @Volatile private var tickerJob: Job? = null

    fun triggerStartup() {
        scope.launch { runSync(force = true) }
    }

    fun onScreenVisible(visible: Boolean) {
        foreground = visible
        isAppForeground = visible
        if (!visible) {
            tickerJob?.cancel()
            tickerJob = null
            return
        }
        scope.launch { runSync(force = false) }
        if (tickerJob?.isActive != true) {
            tickerJob = scope.launch {
                while (foreground) {
                    delay(liveIntervalMs)
                    if (foreground) runSync(force = true)
                }
            }
        }
    }

    fun onNetworkLost() {
        wasOffline = true
    }

    fun onNetworkAvailable() {
        val elapsed = now() - lastSyncAt
        val due = wasOffline || (foreground && (lastSyncFailed || elapsed >= reconnectDebounceMs))
        if (!due) return
        wasOffline = false
        if (foreground || lastSyncAt == 0L) {
            scope.launch { runSync(force = true) }
        }
    }

    /** Registers a process-scoped default network callback once; uses ACCESS_NETWORK_STATE. */
    fun observeConnectivity(context: Context) {
        if (!connectivityRegistered.compareAndSet(false, true)) return
        runCatching {
            val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = onNetworkAvailable()
                override fun onLost(network: Network) = onNetworkLost()
            })
        }
    }

    private suspend fun runSync(force: Boolean) {
        val startedAt = now()
        if (!force && !lastSyncFailed && lastSyncAt > 0L && startedAt - lastSyncAt < foregroundDebounceMs) return
        if (!syncing.compareAndSet(false, true)) return
        try {
            val ok = try {
                syncAction()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                false
            }
            lastSyncAt = now()
            lastSyncFailed = !ok
        } finally {
            syncing.set(false)
        }
    }

    companion object {
        const val FOREGROUND_DEBOUNCE_MS = 30_000L
        const val LIVE_CHECK_INTERVAL_MS = 120_000L
        const val RECONNECT_DEBOUNCE_MS = 10_000L

        /** Shared foreground flag so [BackgroundUpdateWorker] skips shade duplicates while iCode is open. */
        @Volatile
        var isAppForeground: Boolean = false
    }
}
