package dev.icode.mobile.data.phone

import android.os.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Reactive, profile-driven screen settling for [AndroidPhoneControl] (docs/voice-and-phone-control.md).
 * Wakes directly from [PhoneService.eventTicks] instead of polling on a fixed timer, accounts for
 * events fired before gesture lift (`ACTION_DOWN`) so browser `onclick` DOM flushes aren't cut short,
 * and remains strictly bounded.
 */
internal object PhoneSettler {
    enum class Profile(val startWindowMillis: Long, val quietMillis: Long, val capMillis: Long) {
        /** Direct verified edits (ACTION_SET_TEXT), toggles, or standalone quiet reads. */
        Quick(startWindowMillis = 60L, quietMillis = 50L, capMillis = 450L),

        /** Standard native taps, scrolls, drags, and editor keys. */
        Action(startWindowMillis = 160L, quietMillis = 110L, capMillis = 1_100L),

        /** Web taps/submits (Blink AXTree batch flush ~200-250 ms), links, and app/Settings launches. */
        Navigation(startWindowMillis = 320L, quietMillis = 180L, capMillis = 1_800L),
    }

    suspend fun settle(since: Long, profile: Profile = Profile.Action): Long {
        val start = SystemClock.uptimeMillis()
        while (true) {
            val service = PhoneService.current.value ?: return SystemClock.uptimeMillis()
            val now = SystemClock.uptimeMillis()
            val last = service.lastEvent
            val changed = last > since
            val elapsed = now - start
            // When settling after an action (since > 0), never count silence before the action finished
            // (e.g. an ACTION_DOWN focus event) toward the post-action quiet window.
            val quietAnchor = if (since > 0L) maxOf(last, start) else last
            val quiet = now - quietAnchor
            when {
                elapsed >= profile.capMillis -> return now
                !changed && elapsed >= profile.startWindowMillis -> return now
                changed && quiet >= profile.quietMillis -> return now
            }
            val remainingCap = (profile.capMillis - elapsed).coerceAtLeast(1L)
            val waitMillis = if (!changed) {
                minOf(profile.startWindowMillis - elapsed, remainingCap)
            } else {
                minOf(profile.quietMillis - quiet, remainingCap)
            }.coerceAtLeast(1L)
            // Wake immediately if another accessibility event arrives, otherwise return cleanly at deadline.
            withTimeoutOrNull(waitMillis) {
                service.eventTicks.first { it > last }
            }
        }
    }

    /** Waits for a loading browser screen to finish up to [LOAD_CAP_MILLIS], boundedly. */
    suspend fun waitWhileLoading(
        readScreen: suspend () -> PhoneTree.Read,
        isStillLoading: (() -> Boolean)? = null,
    ): PhoneTree.Read {
        val start = SystemClock.uptimeMillis()
        var current = readScreen()
        if (!current.screen.loading) return current
        while (SystemClock.uptimeMillis() - start < LOAD_CAP_MILLIS) {
            val service = PhoneService.current.value
            val seen = service?.lastEvent ?: 0L
            if (service != null) {
                withTimeoutOrNull(LOAD_POLL_MILLIS) { service.eventTicks.first { it > seen } }
            } else {
                delay(LOAD_POLL_MILLIS)
            }
            if (isStillLoading != null && isStillLoading()) continue
            current = readScreen()
            if (!current.screen.loading) return current
        }
        return readScreen()
    }

    /**
     * Bounded extra wait run ONLY when an action initially reports no visible screen change:
     * gives slow custom wheel/spring animations or late DOM flushes up to [LATE_ANIM_MILLIS] to finish.
     */
    suspend fun waitForLateAnimation(service: PhoneService) {
        val seen = service.lastEvent
        val arrived = withTimeoutOrNull(LATE_ANIM_MILLIS) { service.eventTicks.first { it > seen } }
        if (arrived != null) {
            settle(arrived, profile = Profile.Quick)
        }
    }

    const val LATE_ANIM_MILLIS = 300L
    const val LOAD_POLL_MILLIS = 220L
    const val LOAD_CAP_MILLIS = 3_500L
}
