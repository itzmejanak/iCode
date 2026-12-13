package dev.icode.mobile.data.phone

import android.os.SystemClock
import kotlinx.coroutines.delay

/**
 * Adaptive screen settling for [AndroidPhoneControl] (docs/voice-and-phone-control.md):
 * native UI acts settle quickly once window events go quiet; browser clicks and URL opens allow
 * a slightly longer start window so async page loads don't return the stale pre-click page, while
 * remaining strictly bounded.
 */
internal object PhoneSettler {
    suspend fun settle(since: Long, webNavigation: Boolean = false) {
        val start = SystemClock.uptimeMillis()
        val startWindow = if (webNavigation) WEB_START_MILLIS else START_MILLIS
        val cap = if (webNavigation) WEB_CAP_MILLIS else CAP_MILLIS
        while (true) {
            val service = PhoneService.current.value ?: return
            val now = SystemClock.uptimeMillis()
            val changed = service.lastEvent > since
            val quiet = now - service.lastEvent
            when {
                now - start >= cap -> return
                !changed && now - start >= startWindow -> return
                changed && quiet >= QUIET_MILLIS -> return
            }
            delay(STEP_MILLIS)
        }
    }

    /** Waits for a loading browser screen to finish up to [LOAD_CAP_MILLIS], polling boundedly. */
    suspend fun waitWhileLoading(readScreen: suspend () -> PhoneTree.Read): PhoneTree.Read {
        val start = SystemClock.uptimeMillis()
        var current = readScreen()
        while (current.screen.loading && SystemClock.uptimeMillis() - start < LOAD_CAP_MILLIS) {
            delay(LOAD_POLL_MILLIS)
            current = readScreen()
        }
        return current
    }

    const val START_MILLIS = 500L
    const val WEB_START_MILLIS = 1_100L
    const val QUIET_MILLIS = 300L
    const val STEP_MILLIS = 50L
    const val CAP_MILLIS = 3_000L
    const val WEB_CAP_MILLIS = 4_000L
    const val LOAD_POLL_MILLIS = 350L
    const val LOAD_CAP_MILLIS = 3_500L
}
