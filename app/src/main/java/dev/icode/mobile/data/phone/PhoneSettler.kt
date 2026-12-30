package dev.icode.mobile.data.phone

import android.os.SystemClock
import dev.icode.mobile.domain.phone.PhoneProving
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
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

    /**
     * Until what an act at [since] set off is on the screen; just until the screen rests when [since] is 0.
     * With [answerMillis], calm counts only from its answer, awaited for that long at most: the press a [watch]
     * reports, or a window that opened.
     */
    suspend fun settle(since: Long, profile: Profile = Profile.Action, watch: PhoneReports.Watch? = null, answerMillis: Long = 0L): Long {
        val start = SystemClock.uptimeMillis()
        val limits = PhoneProving.Limits(profile.startWindowMillis, profile.quietMillis, profile.capMillis, answerMillis)
        while (true) {
            val service = PhoneService.current.value ?: return SystemClock.uptimeMillis()
            val heard = watch?.heard?.value ?: 0
            val pressed = watch?.reports()?.firstOrNull()?.at
            val last = service.lastEvent
            val answered = if (watch == null && answerMillis == 0L) null else pressed ?: service.lastWindowChange.takeIf { it > since }
            val left = PhoneProving.left(SystemClock.uptimeMillis(), start, since, last, answered, limits)
            if (left <= 0L) return SystemClock.uptimeMillis()
            // The next change or press is looked at when it comes, not when the time is up.
            withTimeoutOrNull(left) {
                val change = service.eventTicks.filter { it > last }
                if (watch == null) change.first() else merge(change, watch.heard.filter { it > heard }).first()
            }
        }
    }

    /**
     * Waits for a loading page to finish up to [LOAD_CAP_MILLIS], but for an app's [bar] that stands still, as one of
     * the storage used does, only [BAR_STANDS_MILLIS]: a web page's stands while its server is slow. And up to
     * [EMPTY_CAP_MILLIS] for a window when one has gone and the next is not there yet.
     */
    suspend fun waitWhileLoading(
        readScreen: suspend () -> PhoneTree.Read,
        bar: () -> PhoneTree.LoadingBar?,
    ): PhoneTree.Read {
        val start = SystemClock.uptimeMillis()
        var current = readScreen()
        while (current.screen.app.isEmpty() && SystemClock.uptimeMillis() - start < EMPTY_CAP_MILLIS) {
            delay(EMPTY_POLL_MILLIS)
            current = readScreen()
        }
        if (!current.screen.loading) return current
        var progress: Float? = null
        var movedAt = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() - start < LOAD_CAP_MILLIS) {
            val service = PhoneService.current.value
            val seen = service?.lastEvent ?: 0L
            if (service != null) {
                withTimeoutOrNull(LOAD_POLL_MILLIS) { service.eventTicks.first { it > seen } }
            } else {
                delay(LOAD_POLL_MILLIS)
            }
            val loads = bar()
            if (loads != null) {
                val now = SystemClock.uptimeMillis()
                if (loads.progress == null || loads.progress != progress) movedAt = now
                progress = loads.progress
                if (!current.screen.web && now - movedAt >= BAR_STANDS_MILLIS) break
                continue
            }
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
    const val BAR_STANDS_MILLIS = 700L
    const val EMPTY_CAP_MILLIS = 700L
    const val EMPTY_POLL_MILLIS = 40L
}
