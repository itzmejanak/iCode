package dev.icode.mobile.bench

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.data.phone.PhoneService
import dev.icode.mobile.data.phone.PhoneTree
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Two questions only a phone can answer (docs/phone-control-steps.md, 2.3), asked before iCode is built on
 * the answers; this goes once they are written down. One: may a window of iCode's take the focus for a
 * moment to read the clipboard, and what does the app under it lose by that? Two: what does the phone
 * report by itself when a field gets focus or text, how soon, and does switching those reports on while the
 * service runs disturb the keyboard (#58)? Texts are compared, never told: neither the user's clipboard,
 * which is put back, nor anything typed is in the answers.
 */
internal class PhoneTrials(
    private val app: Context,
    private val phone: PhoneControl,
    private val reports: ProofReports,
    private val show: suspend (ProofCase, Int) -> String,
    private val nextRun: () -> Int,
) {
    private val service = PhoneService.current.value ?: throw ProofStopped("Phone control is off")
    private var front = ""

    suspend fun run(say: (String) -> Unit) {
        listOf(ProofCase.Mixed, ProofCase.Lines, ProofCase.Choices).forEach { names(it, say) }
        listOf(ProofCase.Editor, ProofCase.Growing, ProofCase.Mixed).forEach { sets(it, say) }
        clipboard(say)
        events(say)
    }

    // A text set directly: does the page's own code hear it? Asked for 3.4, before the keyboard is given up for it

    private suspend fun sets(case: ProofCase, say: (String) -> Unit) {
        val run = open(case)
        val job = PhoneProofJobs.all.single { it.place == case }
        job.tasks(run).filter { it.step.act == ProofAct.Type }.forEach { task ->
            val read = PhoneTree.read(service, 0)
            val node = PhoneProofJobs.find(read.screen, front, task.step, job.headings)?.let { read.nodes[it.path] } ?: return@forEach say("set, ${case.id} ${task.step.item}: not in view")
            val taken = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, task.wanted) })
            // Longer than the React-style field takes to draw its own copy again.
            delay(REST_MILLIS * 2)
            val states = reports.after(run, System.currentTimeMillis(), PAGE_MILLIS)?.states.orEmpty()
            val item = states.lastOrNull()?.items?.get(task.step.item)
            node.refresh()
            say(
                "set, ${case.id} ${task.step.item} (${node.className}, several lines ${yes(node.isMultiLine)}): taken ${yes(taken)}, shown ${yes(item?.shown == task.wanted)}, heard ${yes(item?.heard == task.wanted)}" +
                    ", in no other field ${yes(states.none { state -> state.items.any { (name, other) -> name != task.step.item && task.mark in other.shown } })}, read back ${yes(node.text?.toString()?.trim() == task.wanted.trim())}",
            )
        }
    }

    // What Chrome hands over: where the names of its fields and choices are

    private suspend fun names(case: ProofCase, say: (String) -> Unit) {
        open(case)
        fun tell(node: AccessibilityNodeInfo, depth: Int) {
            val id = node.viewIdResourceName.orEmpty()
            if (node.isEditable || node.isCheckable || "progress" in id || node.className.contains("Spinner") || (node.isClickable && node.className.contains("Button") && "chrome:id" !in id)) {
                val extras = node.extras.keySet().filter { "chrome" in it.lowercase() || "label" in it.lowercase() || "description" in it.lowercase() }
                    .joinToString { key -> "${key.substringAfterLast('.')}=${node.extras.getCharSequence(key)}" }
                @Suppress("DEPRECATION") // Its successor is Android 16's.
                val label = node.labeledBy
                say(
                    "names, ${case.id}: ${node.className} id=$id visible=${node.isVisibleToUser} text=${node.text} description=${node.contentDescription} hint=${node.hintText} state=${node.stateDescription}" +
                        " tooltip=${node.tooltipText} labeledBy=${label?.text ?: label?.contentDescription} range=${node.rangeInfo != null} children=${node.childCount} [$extras]",
                )
            }
            if (depth < TREE_DEPTH) for (i in 0 until node.childCount) node.getChild(i)?.let { tell(it, depth + 1) }
        }
        service.rootInActiveWindow?.takeIf { it.packageName?.toString() == front }?.let { tell(it, 0) }
    }

    // The clipboard window

    private suspend fun clipboard(say: (String) -> Unit) {
        val manager = app.getSystemService(ClipboardManager::class.java)
        // Overwritten only when it can be put back: read whole, and words alone. A copied file cannot be given again.
        val users = focused { manager.primaryClip to manager.hasPrimaryClip() } ?: return say("clipboard: the window never got the focus, so it was left alone")
        val (kept, any) = users.first
        say("clipboard: the window got the focus in ${users.second} ms, what was there ${if (kept != null) "was read" else if (any) "was withheld" else "is nothing"}")
        val items = kept?.let { clip -> List(clip.itemCount, clip::getItemAt) }.orEmpty()
        if ((kept == null && any) || items.any { it.uri != null || it.intent != null }) return say("clipboard: it could not be put back, so it was left alone")
        val text = "icode proof ${SystemClock.elapsedRealtimeNanos()}"
        fun holds() = manager.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString() == text
        try {
            manager.setPrimaryClip(ClipData.newPlainText("iCode proof", text))
            say("clipboard: written from behind, read back without the window: ${yes(holds())}")
            over("nothing open", ProofCase.Form, opens = null, option = null, say, ::holds)
            over("a native list open", ProofCase.Form, opens = "Small", option = "Large", say, ::holds)
            over("Chrome's list open", ProofCase.Choices, opens = "Choose", option = "Nepal", say, ::holds)
            over("a drawn list open", ProofCase.Choices, opens = "Free", option = "Pro", say, ::holds)
            overField(say, ::holds)
        } finally {
            withContext(NonCancellable) { kept?.let(manager::setPrimaryClip) ?: manager.clearPrimaryClip() }
        }
    }

    private suspend fun over(what: String, case: ProofCase, opens: String?, option: String?, say: (String) -> Unit, holds: () -> Boolean) {
        open(case)
        if (opens != null) act(ProofDo(ProofAct.Tap, listOf(opens)), PhoneAct.Tap())
        val before = option?.let { sees(it) }
        val read = focused(holds)
        delay(REST_MILLIS)
        say("clipboard, $what: read ${yes(read?.first == true)}, focus in ${read?.second} ms" + if (option == null) "" else ", list open before ${yes(before == true)}, after ${yes(sees(option))}")
    }

    /** A field that is being written in: does it keep the focus and its keyboard session? */
    private suspend fun overField(say: (String) -> Unit, holds: () -> Boolean) {
        listOf(ProofCase.Form to ProofDo(ProofAct.Type, listOf("Notes")), ProofCase.Editor to ProofDo(ProofAct.Type, listOf("Notes"))).forEach { (case, field) ->
            open(case)
            act(field, PhoneAct.Type("written before"))
            val had = focus()
            val session = service.imeSessionId
            val read = focused(holds)
            delay(REST_MILLIS)
            say("clipboard, writing in ${case.id}: read ${yes(read?.first == true)}, focus in ${read?.second} ms, same field focused after ${yes(had != null && had == focus())}, keyboard sessions +${service.imeSessionId - session}, active ${yes(service.imeActive)}")
        }
    }

    /** [read] while a window of iCode's, one pixel wide, has the focus; and how long it took to get it. Null when it never did. */
    private suspend fun <T> focused(read: () -> T): Pair<T, Long>? = withContext(Dispatchers.Main) {
        val windows = service.getSystemService(WindowManager::class.java)
        val got = CompletableDeferred<Unit>()
        val view = object : View(service) {
            override fun onWindowFocusChanged(has: Boolean) {
                super.onWindowFocusChanged(has)
                if (has) got.complete(Unit)
            }
        }
        // Focusable, yet no partner of the keyboard: that one stays the app's.
        val flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
        val began = SystemClock.elapsedRealtime()
        windows.addView(view, WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT).apply { title = "iCode proof" })
        try {
            withTimeoutOrNull(FOCUS_MILLIS) { got.await() }?.let { (SystemClock.elapsedRealtime() - began).let { took -> read() to took } }
        } finally {
            windows.removeViewImmediate(view)
        }
    }

    // The phone's own reports

    private class Heard(val type: Int, val at: Long, val sent: Long, val text: String, val source: AccessibilityNodeInfo?)

    private suspend fun events(say: (String) -> Unit) {
        val heard = CopyOnWriteArrayList<Heard>()
        val types = service.serviceInfo.eventTypes
        val delay = service.serviceInfo.notificationTimeout
        service.onHeard = { event -> if (event.eventType and WANTED != 0) heard += Heard(event.eventType, SystemClock.uptimeMillis(), event.eventTime, event.text.joinToString("\n"), event.source) }
        try {
            typed("as it is now", ProofCase.Editor, heard, say)
            // Switched on while a field is being written in: the moment it could do harm.
            val had = focus()
            val session = service.imeSessionId
            listen(types or WANTED, 0L)
            delay(REST_MILLIS)
            say("reports on: same field focused ${yes(had != null && had == focus())}, keyboard sessions +${service.imeSessionId - session}, active ${yes(service.imeActive)}")
            listOf(ProofCase.Editor, ProofCase.Form, ProofCase.Growing).forEach { typed("reports on", it, heard, say) }
            val again = service.imeSessionId
            listen(types, delay)
            delay(REST_MILLIS)
            say("reports off: keyboard sessions +${service.imeSessionId - again}, active ${yes(service.imeActive)}")
            typed("off again", ProofCase.Editor, heard, say)
        } finally {
            service.onHeard = null
            withContext(NonCancellable) { listen(types, delay) }
        }
    }

    private suspend fun listen(types: Int, delayMillis: Long) = withContext(Dispatchers.Main) {
        val info: AccessibilityServiceInfo = service.serviceInfo
        info.eventTypes = types
        info.notificationTimeout = delayMillis
        service.serviceInfo = info
    }

    /** Every text field of [case] in view written once: what the phone said of it, and what the page did. */
    private suspend fun typed(way: String, case: ProofCase, heard: MutableList<Heard>, say: (String) -> Unit) {
        val run = open(case)
        val job = PhoneProofJobs.all.single { it.place == case }
        job.tasks(run).filter { it.step.act == ProofAct.Type }.forEach { task ->
            heard.clear()
            val began = SystemClock.uptimeMillis()
            val answer = act(task.step, PhoneAct.Type(task.wanted), job.headings) ?: return@forEach
            val took = SystemClock.uptimeMillis() - began
            delay(REST_MILLIS)
            reports.after(run, System.currentTimeMillis(), PAGE_MILLIS)
            val item = reports.of(run).states.lastOrNull()?.items?.get(task.step.item)
            val focus = heard.firstOrNull { it.type == AccessibilityEvent.TYPE_VIEW_FOCUSED }
            val texts = heard.filter { it.type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED }
            val whole = texts.firstOrNull { task.wanted.lines().last() in it.text || task.wanted.lines().last() in it.source?.text?.toString().orEmpty() }
            say(
                "$way, ${case.id} ${task.step.item}: $answer in $took ms, page right ${yes(item?.shown == task.wanted && item.heard == task.wanted)}" +
                    ", focus ${after(focus, began)}, text ${after(whole, began)} of ${texts.size}" +
                    ", words in the report ${yes(texts.any { task.mark in it.text })}, in its source ${yes(texts.any { task.mark in it.source?.text?.toString().orEmpty() })}, source focused ${yes(whole?.source?.isFocused == true)}",
            )
        }
    }

    private fun after(heard: Heard?, began: Long) = if (heard == null) "not reported" else "sent +${heard.sent - began} heard +${heard.at - began}"

    // Steps

    private suspend fun open(case: ProofCase): Int {
        val run = nextRun()
        front = show(case, run)
        reports.after(run, at = 0, OPEN_MILLIS) ?: throw ProofStopped("The page did not open")
        delay(REST_MILLIS)
        return run
    }

    /** [act] on the element [step] means, and how that went; null when it is not in view. */
    private suspend fun act(step: ProofDo, act: PhoneAct, headings: Set<String> = emptySet()): String? {
        val screen = phone.screen()
        if (screen.app != front) throw ProofStopped("${screen.app} is in front, not $front")
        val element = PhoneProofJobs.find(screen, front, step, headings) ?: return null
        return try {
            phone.act(element.number, act)
            "done"
        } catch (refused: PhoneException) {
            "refused"
        }
    }

    private suspend fun sees(option: String) = PhoneProofJobs.find(phone.screen(), front, ProofDo(ProofAct.Tap, listOf(option))) != null

    private fun focus(): AccessibilityNodeInfo? = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)

    private fun yes(is_: Boolean) = if (is_) "yes" else "NO"

    private companion object {
        const val REST_MILLIS = 600L
        const val FOCUS_MILLIS = 1_000L
        const val PAGE_MILLIS = 2_000L
        const val OPEN_MILLIS = 10_000L
        const val TREE_DEPTH = 40
        const val WANTED = AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED or AccessibilityEvent.TYPE_VIEW_FOCUSED or AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED
    }
}
