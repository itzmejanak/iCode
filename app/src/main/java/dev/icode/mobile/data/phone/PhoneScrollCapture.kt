package dev.icode.mobile.data.phone

import android.os.SystemClock
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhonePoint
import dev.icode.mobile.domain.phone.PhoneRefusals
import dev.icode.mobile.domain.phone.PhoneScreen
import dev.icode.mobile.domain.phone.PhoneScrollDistance
import dev.icode.mobile.domain.phone.PhoneScrollSweep
import dev.icode.mobile.domain.phone.PhoneSwipes
import dev.icode.mobile.domain.phone.PhoneWeb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Executes multi-swipe or long-distance scrolls step by step, capturing deduplicated read-only
 * intermediate viewports via [PhoneScrollSweep] and stopping early when the end is reached.
 */
internal object PhoneScrollCapture {
    suspend fun swipeAndCapture(
        service: PhoneService,
        own: String,
        gestures: PhoneGestures,
        nodeActions: PhoneNodeActions,
        stage: PhoneActionStage,
        direction: PhoneDirection,
        distance: PhoneScrollDistance,
        count: Int,
        initial: PhoneTree.Read?,
        nextReadId: () -> Int,
        recordRead: (PhoneTree.Read) -> Unit,
        onSettled: (Long) -> Unit,
        refusedMessage: String,
    ): String {
        val total = count.coerceIn(1, MAX_SWIPES)
        val m = service.resources.displayMetrics
        val (x1, y1, x2, y2) = PhoneSwipes.across(m.widthPixels, m.heightPixels, direction, distance)
        val dur = PhoneSwipes.scrollDurationMillis(distance)
        val intermediates = mutableListOf<PhoneScreen>()
        val startedSweep = SystemClock.uptimeMillis()
        var latest = initial
        var previous = initial?.screen
        var done = 0
        var reachedEnd = false

        for (i in 0 until total) {
            currentCoroutineContext().ensureActive()
            if (i > 0 && SystemClock.uptimeMillis() - startedSweep >= SWEEP_BUDGET_MS) break
            if (nodeActions.atTop(latest, direction, x1, y1)) {
                if (i == 0) return PhoneScreenActs.AT_TOP
                reachedEnd = true
                break
            }
            if (i == 0 && previous != null) intermediates += previous
            stage.beforeSwipe(PhonePoint(x1.toFloat(), y1.toFloat()), PhonePoint(x2.toFloat(), y2.toFloat()), dur)
            val started = SystemClock.uptimeMillis()
            if (!gestures.drag(service, x1, y1, x2, y2, dur)) break
            done++
            val settled = PhoneSettler.settle(started, profile = PhoneSettler.Profile.Quick)
            onSettled(settled)
            val read = withContext(Dispatchers.Default) { PhoneTree.read(service, nextReadId(), own) }
            recordRead(read)
            latest = read
            val curr = read.screen
            if (previous != null && !PhoneWeb.changed(previous, curr)) {
                reachedEnd = true
                break
            }
            if (i < total - 1) intermediates += curr
            previous = curr
        }
        if (done == 0) throw PhoneException(refusedMessage)
        val finalScreen = previous ?: error("unreachable")
        return PhoneScrollSweep.build(intermediates, finalScreen, total, done, reachedEnd, direction)
    }

    suspend fun scrollElementAndCapture(
        service: PhoneService,
        own: String,
        read: PhoneTree.Read,
        elementNumber: Int,
        nodeActions: PhoneNodeActions,
        stage: PhoneActionStage,
        direction: PhoneDirection,
        distance: PhoneScrollDistance,
        count: Int,
        nextReadId: () -> Int,
        recordRead: (PhoneTree.Read) -> Unit,
        onSettled: (Long) -> Unit,
    ): String {
        val total = count.coerceIn(1, MAX_SWIPES)
        val el = read.screen.elements.firstOrNull { it.number == elementNumber }
            ?: throw PhoneException("Screen ${read.screen.id} has no element $elementNumber: read the screen again")
        PhoneRefusals.refusal(read.screen, el, own)?.let { throw PhoneException(it) }
        val intermediates = mutableListOf(read.screen)
        val startedSweep = SystemClock.uptimeMillis()
        var previous: PhoneScreen = read.screen
        var currentRead: PhoneTree.Read = read
        var done = 0
        var reachedEnd = false

        for (i in 0 until total) {
            currentCoroutineContext().ensureActive()
            if (i > 0 && SystemClock.uptimeMillis() - startedSweep >= SWEEP_BUDGET_MS) break
            val node = currentRead.screen.elements.firstOrNull { it.number == elementNumber }?.let { currentRead.nodes[it.path] }?.takeIf { it.refresh() }
                ?: run {
                    // After scrolling inside WebView/RecyclerView, match the active scrollable container again.
                    if (i == 0) throw PhoneException("Element $elementNumber is no longer on the screen: read it again")
                    currentRead.screen.elements.firstOrNull { it.role == el.role && it.abilities.isNotEmpty() }
                        ?.let { currentRead.nodes[it.path]?.takeIf { n -> n.refresh() } }
                        ?: break
                }
            val live = PhoneTargets.place(node).takeUnless { it.empty } ?: el.bounds
            stage.beforeScroll(live, direction)
            val started = SystemClock.uptimeMillis()
            try {
                nodeActions.scroll(service, node, live, direction, distance, count = 1, inWeb = el.inWeb)
            } catch (end: PhoneException) {
                if (i == 0) throw end
                reachedEnd = true
                break
            }
            done++
            val settled = PhoneSettler.settle(started, profile = PhoneSettler.Profile.Quick)
            onSettled(settled)
            val next = withContext(Dispatchers.Default) { PhoneTree.read(service, nextReadId(), own) }
            recordRead(next)
            if (!PhoneWeb.changed(previous, next.screen)) {
                reachedEnd = true
                break
            }
            if (i < total - 1) intermediates += next.screen
            previous = next.screen
            currentRead = next
        }
        return PhoneScrollSweep.build(intermediates, previous, total, done, reachedEnd, direction)
    }

    private const val MAX_SWIPES = 5
    private const val SWEEP_BUDGET_MS = 8_000L
}
