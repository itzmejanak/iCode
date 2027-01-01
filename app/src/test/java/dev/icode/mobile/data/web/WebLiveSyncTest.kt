package dev.icode.mobile.data.web

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import dev.icode.mobile.domain.UpdateCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebLiveSyncTest {

    private suspend fun waitFor(condition: () -> Boolean) {
        withTimeout(3_000L) {
            while (!condition()) delay(10L)
        }
    }

    @Test
    fun `startup syncs immediately and foreground debounces within 30s unless prior failed`() = runBlocking {
        val now = AtomicLong(1_000L)
        val calls = AtomicInteger(0)
        val shouldSucceed = AtomicBoolean(true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val sync = WebLiveSync(
                scope = scope,
                syncAction = {
                    calls.incrementAndGet()
                    shouldSucceed.get()
                },
                now = now::get,
                foregroundDebounceMs = 30_000L,
                liveIntervalMs = 60_000L,
                reconnectDebounceMs = 10_000L,
            )

            sync.triggerStartup()
            waitFor { calls.get() == 1 }
            assertEquals(1, calls.get())

            // Rapid resume inside 30s window is debounced.
            now.addAndGet(10_000L)
            sync.onScreenVisible(true)
            delay(50L)
            assertEquals(1, calls.get())

            // Resume past 30s window syncs immediately.
            sync.onScreenVisible(false)
            now.addAndGet(31_000L)
            sync.onScreenVisible(true)
            waitFor { calls.get() == 2 }
            assertEquals(2, calls.get())

            // Failure bypasses debounce on the next foreground resume.
            shouldSucceed.set(false)
            sync.onScreenVisible(false)
            now.addAndGet(31_000L)
            sync.onScreenVisible(true)
            waitFor { calls.get() == 3 }
            assertEquals(3, calls.get())

            sync.onScreenVisible(false)
            now.addAndGet(5_000L)
            sync.onScreenVisible(true)
            waitFor { calls.get() == 4 }
            assertEquals(4, calls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `live foreground ticker repeats while visible and stops immediately on background`() = runBlocking {
        val now = AtomicLong(100_000L)
        val calls = AtomicInteger(0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val sync = WebLiveSync(
                scope = scope,
                syncAction = { calls.incrementAndGet(); true },
                now = now::get,
                foregroundDebounceMs = 30_000L,
                liveIntervalMs = 40L,
            )

            sync.onScreenVisible(true)
            waitFor { calls.get() >= 2 }
            sync.onScreenVisible(false)
            delay(30L)
            val frozen = calls.get()
            delay(150L)
            assertEquals(frozen, calls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `offline to online transition triggers immediate catch-up sync`() = runBlocking {
        val now = AtomicLong(10_000L)
        val calls = AtomicInteger(0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val sync = WebLiveSync(
                scope = scope,
                syncAction = { calls.incrementAndGet(); true },
                now = now::get,
                foregroundDebounceMs = 30_000L,
                liveIntervalMs = 60_000L,
                reconnectDebounceMs = 10_000L,
            )

            sync.onScreenVisible(true)
            waitFor { calls.get() == 1 }

            // Still inside debounce window, but losing & regaining network forces catch-up.
            now.addAndGet(2_000L)
            sync.onNetworkLost()
            sync.onNetworkAvailable()
            waitFor { calls.get() == 2 }
            assertEquals(2, calls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `overlapping sync triggers are single-flight deduplicated`() = runBlocking {
        val gate = CompletableDeferred<Boolean>()
        val entered = CompletableDeferred<Unit>()
        val calls = AtomicInteger(0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val sync = WebLiveSync(
                scope = scope,
                syncAction = {
                    calls.incrementAndGet()
                    entered.complete(Unit)
                    gate.await()
                },
                now = { 100_000L },
                liveIntervalMs = 60_000L,
            )

            sync.triggerStartup()
            entered.await()
            sync.onNetworkLost()
            sync.onNetworkAvailable()
            sync.onScreenVisible(true)
            delay(50L)
            assertEquals(1, calls.get())

            gate.complete(true)
            delay(50L)
            assertEquals(1, calls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `shouldNotifyRelease deduplicates versions respects foreground and allows required`() {
        assertFalse(BackgroundUpdateScheduler.shouldNotifyRelease("1.1.0", false, null, null, foreground = true))
        assertTrue(BackgroundUpdateScheduler.shouldNotifyRelease("1.1.0", false, null, null, foreground = false))
        assertFalse(BackgroundUpdateScheduler.shouldNotifyRelease("1.1.0", false, "1.1.0", null, foreground = false))
        assertFalse(BackgroundUpdateScheduler.shouldNotifyRelease("1.1.0", false, null, "1.1.0", foreground = false))
        assertTrue(BackgroundUpdateScheduler.shouldNotifyRelease("1.1.1", false, "1.1.0", "1.1.0", foreground = false))
        assertTrue(BackgroundUpdateScheduler.shouldNotifyRelease("1.1.0", true, null, "1.1.0", foreground = false))
        assertFalse(BackgroundUpdateScheduler.shouldNotifyRelease("1.1.0", true, "1.1.0", "1.1.0", foreground = false))
    }

    @Test
    fun `dismissUpdateFailure restores offer or idle and ignores active states`() {
        val offer = UpdateCheck.Available("1.6.0", "https://example.invalid/a.apk", "abc", required = false)
        assertEquals(offer, WebCoordinator.dismissUpdateFailure(UpdateCheck.Failed("offline", offer)))
        assertEquals(UpdateCheck.Idle, WebCoordinator.dismissUpdateFailure(UpdateCheck.Failed("offline", null)))
        val downloading = UpdateCheck.Downloading("1.6.0", 1, 2, "https://example.invalid/a.apk", "abc", false)
        assertEquals(downloading, WebCoordinator.dismissUpdateFailure(downloading))
        val ready = UpdateCheck.ReadyToInstall("1.6.0", "/tmp/a.apk", "https://example.invalid/a.apk", "abc", false)
        assertEquals(ready, WebCoordinator.dismissUpdateFailure(ready))
    }
}
