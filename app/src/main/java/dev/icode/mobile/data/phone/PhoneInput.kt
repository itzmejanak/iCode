package dev.icode.mobile.data.phone

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhonePoint
import dev.icode.mobile.domain.phone.PhoneTyping
import dev.icode.mobile.domain.phone.PhoneTyping.Into
import dev.icode.mobile.domain.phone.PhoneTyping.Outcome
import dev.icode.mobile.domain.phone.PhoneTyping.Way
import dev.icode.mobile.domain.phone.ShizukuState
import kotlinx.coroutines.delay

/**
 * Text and keys for the phone's fields (docs/phone-control-engine.md, 4). Each field has one way in, chosen
 * by [PhoneTyping.way]. Another is tried only while nothing has been written, and what a field holds is
 * read back before iCode says that it typed. The soft keyboard stays away meanwhile (#60).
 */
internal class PhoneInput(
    private val gestures: PhoneGestures,
    private val shizuku: ShizukuShell,
) {
    /** A field iCode wrote in, and what it held then: read again later, it shows whether the text stayed. */
    class Written(private val node: AccessibilityNodeInfo, private val held: String) {
        /** What it holds now instead; null when it is as it was, or gone. */
        fun lost(): String? = if (node.refresh()) heldBy(node).takeUnless { PhoneTyping.kept(held, it) } else null
    }

    class Typed(val said: String, val written: Written? = null)

    /** Types into [node]. [at] is where a finger can touch it, for a field that takes the focus no other way. */
    suspend fun typeInto(
        service: PhoneService,
        node: AccessibilityNodeInfo,
        act: PhoneAct.Type,
        inWeb: Boolean,
        at: PhonePoint?,
        isTerminal: Boolean = false,
        targetPackage: String? = null,
    ): Typed = service.withKeyboardSuppressed {
        val pkg = targetPackage?.takeIf { it.isNotBlank() } ?: node.packageName?.toString()
        val text = if (act.submit) act.text.removeSuffix("\r\n").removeSuffix("\n").removeSuffix("\r") else act.text
        val noText = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && service.imeInputType == InputType.TYPE_NULL
        if (isTerminal || PhoneTerminalTyping.looksLike(node, pkg, noText)) {
            val place = PhoneTargets.place(node)
            PhoneTerminalTyping.type(service, gestures, shizuku, node, place.centerX, place.centerY, text, pkg)
            return@withKeyboardSuppressed Typed("Typed" + if (act.submit) submit(service, node, pkg) else "")
        }
        node.refresh()
        val before = heldBy(node)
        // Only what was selected before iCode touches the field: some select all they hold once they get the focus.
        val into = if (node.isFocused) PhoneTyping.into(act.replace, node.textSelectionStart, node.textSelectionEnd) else PhoneTyping.into(act.replace, -1, -1)
        val outcome = write(service, node, before, text, into, inWeb, at, pkg)
        if (node.isPassword) return@withKeyboardSuppressed Typed("Typed (password field — masked)" + if (act.submit) submit(service, node, at, pkg) else "")
        val held = heldBy(node)
        val typed = if (into is Into.Selection) "Typed over what was selected" else "Typed"
        val said = if (outcome == Outcome.Changed) "$typed; the field now reads “${held.take(MAX_TOLD)}”" else typed
        // Taken and still not shown: what it showed before is not what it holds.
        val late = outcome == Outcome.Arrived && !PhoneTyping.cut(before) && PhoneTyping.outcome(held, before, text, into) != Outcome.Arrived
        if (act.submit) Typed(said + submit(service, node, at, pkg)) else Typed(said, Written(node, if (late) PhoneTyping.expected(before, text, into) else held))
    }

    /** Types into whichever input or terminal currently holds focus. */
    suspend fun typeFocused(service: PhoneService, act: PhoneAct.Type, targetPackage: String?): String {
        service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { focused ->
            return typeInto(service, focused, act, inWeb = focused.extras?.containsKey(EXTRA_CHROME_ROLE) == true, at = null, targetPackage = targetPackage).said
        }
        // Nothing shows what has the focus. What it holds cannot be known, so it is added to and never cleared (W5).
        return service.withKeyboardSuppressed {
            PhoneImeBridge.waitForConnection(service, targetPackage)
            if (!PhoneImeBridge.commitLines(service, targetPackage, act.text.trimEnd('\r', '\n')) &&
                !(PhoneTerminalTyping.isAsciiLines(act.text) && PhoneTerminalTyping.sendLinesViaShizuku(shizuku, act.text.trimEnd('\r', '\n')))
            ) {
                throw PhoneException("No focused field accepted the text: tap the input first")
            }
            "Typed where the cursor was; what was there is kept" + if (act.submit) submit(service, null, targetPackage) else ""
        }
    }

    /** Writes [text] and gives what came of it; throws when nothing could be written. */
    private suspend fun write(service: PhoneService, node: AccessibilityNodeInfo, before: String, text: String, into: Into, inWeb: Boolean, at: PhonePoint?, pkg: String?): Outcome {
        val takesText = node.actionList.orEmpty().any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
        val keyboard = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        val way = PhoneTyping.way(takesText, inWeb, input = node.inputType != InputType.TYPE_NULL && !node.isMultiLine, keyboard)
        // A text the field took, but does not show yet, must not be written a second time.
        var was = before
        fun came(held: String?) = held != null && PhoneTyping.outcome(held, was, text, into) == Outcome.Arrived
        if (way == Way.Direct) {
            val set = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, PhoneTyping.expected(before, text, into)) }
            if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, set)) {
                if (node.isPassword) return Outcome.Arrived
                awaited(node, before, text, into).let { if (it != Outcome.Nothing) return it }
            }
        }
        if (keyboard) {
            repeat(TRIES) {
                val session = connect(service, node, at, pkg) ?: return@repeat
                if (PhoneTyping.cut(before)) was = PhoneImeBridge.held(service, pkg) ?: before
                if (!node.isPassword && came(PhoneImeBridge.held(service, pkg))) return taken(node, was, text, into)
                if (!PhoneImeBridge.write(service, session, pkg, text, into)) return@repeat
                if (node.isPassword) return Outcome.Arrived
                val sent = SystemClock.uptimeMillis()
                var outcome = awaited(node, was, text, into)
                var held: String? = null
                // A page that is busy with the text answers nobody. One that shows a part of it alone does not show whether it came.
                while (outcome == Outcome.Nothing || (outcome == Outcome.Changed && PhoneTyping.cut(heldBy(node)))) {
                    held = PhoneImeBridge.held(service, pkg)
                    if (held != null || SystemClock.uptimeMillis() - sent >= BUSY_MILLIS) break
                    outcome = awaited(node, was, text, into)
                }
                if (came(held)) return taken(node, was, text, into)
                if (outcome != Outcome.Nothing) return outcome
                throw PhoneException("The keyboard sent the text, but this field does not show it: look at the screen before you try again")
            }
        } else if (focus(node, at, service) && paste(service, node, text, into, before)) {
            awaited(node, before, text, into).let { if (it != Outcome.Nothing || node.isPassword) return it }
        }
        if (PhoneTerminalTyping.isAsciiLines(text) && shizuku.state() == ShizukuState.Ready && focus(node, at, service)) {
            if (!node.isPassword && node.refresh() && came(heldBy(node))) return Outcome.Arrived
            if (into == Into.All && (node.isPassword || before.isNotEmpty())) clearByShizuku(node)
            if (PhoneTerminalTyping.sendLinesViaShizuku(shizuku, text)) {
                awaited(node, before, text, into).let { if (it != Outcome.Nothing || node.isPassword) return it }
            }
        }
        throw PhoneException("Nothing was typed: this field took neither the text nor the keyboard. Tap it first, or hand this step to the user with phone_hand_over")
    }

    /** The field has the text, and a long one takes a while to show: until then nobody can tell whether it keeps it. */
    private suspend fun taken(node: AccessibilityNodeInfo, before: String, text: String, into: Into): Outcome {
        val began = SystemClock.uptimeMillis()
        while (!PhoneTyping.kept(PhoneTyping.expected(before, text, into), heldBy(node)) && SystemClock.uptimeMillis() - began < LATE_MILLIS) {
            delay(POLL_MILLIS)
            if (!node.refresh()) break
        }
        return Outcome.Arrived
    }

    /** All that [node] holds, from its keyboard connection, for a page's field that shows [part] of it; null when that cannot be had. */
    suspend fun whole(service: PhoneService, node: AccessibilityNodeInfo, at: PhonePoint?, part: String): String? = service.withKeyboardSuppressed {
        val pkg = node.packageName?.toString()
        connect(service, node, at, pkg)?.let { PhoneImeBridge.held(service, pkg) }?.takeIf { it.startsWith(part) }
    }

    /** What [node] holds once the text is there, or once it is clear that it will not come. */
    private suspend fun awaited(node: AccessibilityNodeInfo, before: String, text: String, into: Into): Outcome {
        val began = SystemClock.uptimeMillis()
        while (true) {
            val outcome = if (node.refresh()) PhoneTyping.outcome(heldBy(node), before, text, into) else Outcome.Nothing
            if (outcome == Outcome.Arrived || SystemClock.uptimeMillis() - began >= ARRIVE_MILLIS) return outcome
            delay(POLL_MILLIS)
        }
    }

    /** The keyboard on this field: its session once it is proven to be the field's own, or null. */
    private suspend fun connect(service: PhoneService, node: AccessibilityNodeInfo, at: PhonePoint?, pkg: String?): Long? {
        if (node.refresh() && node.isFocused) PhoneImeBridge.awaitOwn(service, node, pkg, since = null, HAD_FOCUS_MILLIS)?.let { return it }
        for (way in focusing(service, node, at)) {
            val before = service.imeSessionId
            if (way()) PhoneImeBridge.awaitOwn(service, node, pkg, since = before, FOCUS_MILLIS)?.let { return it }
        }
        return null
    }

    private suspend fun focus(node: AccessibilityNodeInfo, at: PhonePoint?, service: PhoneService): Boolean {
        if (node.refresh() && node.isFocused) return true
        for (way in focusing(service, node, at)) {
            if (!way()) continue
            val began = SystemClock.uptimeMillis()
            while (SystemClock.uptimeMillis() - began < FOCUS_MILLIS) { if (node.refresh() && node.isFocused) return true; delay(POLL_MILLIS) }
        }
        return false
    }

    /** The field itself is asked first: a finger can miss one that moves, or hit what lies over it (W3). */
    private fun focusing(service: PhoneService, node: AccessibilityNodeInfo, at: PhonePoint?): List<suspend () -> Boolean> = listOf(
        { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) },
        { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        { at != null && node.refresh() && PhoneTargets.place(node).contains(at.x.toInt(), at.y.toInt()) && gestures.tap(service, at.x.toInt(), at.y.toInt()) },
    )

    /** Sends an editor, browser, or terminal keyboard key (Enter, Tab, Escape, Backspace, shortcuts, arrows). */
    suspend fun pressKey(service: PhoneService, key: PhoneKey, expectedPackage: String? = null): String {
        val focused = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val pkg = expectedPackage?.takeIf { it.isNotBlank() } ?: focused?.packageName?.toString()
        val ok = when (key) {
            PhoneKey.Enter -> submitFocused(service, focused, pkg)
            PhoneKey.SelectAll -> selectAll(service, focused, pkg)
            PhoneKey.Copy -> focused?.performAction(AccessibilityNodeInfo.ACTION_COPY) == true ||
                PhoneImeBridge.sendKey(service, KeyEvent.KEYCODE_C, pkg, KeyEvent.META_CTRL_ON) ||
                shizuku.input("keycombination KEYCODE_CTRL_LEFT KEYCODE_C")
            PhoneKey.Paste -> focused?.performAction(AccessibilityNodeInfo.ACTION_PASTE) == true ||
                PhoneImeBridge.sendKey(service, KeyEvent.KEYCODE_V, pkg, KeyEvent.META_CTRL_ON) ||
                shizuku.input("keycombination KEYCODE_CTRL_LEFT KEYCODE_V")
            PhoneKey.Refresh -> PhoneImeBridge.sendKey(service, KeyEvent.KEYCODE_R, pkg, KeyEvent.META_CTRL_ON) ||
                shizuku.input("keycombination KEYCODE_CTRL_LEFT KEYCODE_R")
            PhoneKey.AddressBar -> PhoneImeBridge.sendKey(service, KeyEvent.KEYCODE_L, pkg, KeyEvent.META_CTRL_ON) ||
                shizuku.input("keycombination KEYCODE_CTRL_LEFT KEYCODE_L")
            else -> {
                val code = keyCode(key)
                PhoneImeBridge.sendKey(service, code, pkg) || shizuku.input("keyevent $code")
            }
        }
        if (!ok) throw PhoneException("Could not press ${key.word} without an active input field or Shizuku")
        return "Pressed ${key.word}"
    }

    private fun paste(service: PhoneService, node: AccessibilityNodeInfo, text: String, into: Into, before: String): Boolean {
        val manager = service.getSystemService(ClipboardManager::class.java) ?: return false
        if (into == Into.All && before.isNotEmpty()) selectNodeText(node)
        return runCatching {
            manager.setPrimaryClip(ClipData.newPlainText("iCode", text))
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }.getOrDefault(false)
    }

    private suspend fun clearByShizuku(node: AccessibilityNodeInfo) {
        if (!selectNodeText(node) && !shizuku.input("keycombination KEYCODE_CTRL_LEFT KEYCODE_A")) return
        delay(KEY_GAP_MILLIS)
        shizuku.input("keyevent ${KeyEvent.KEYCODE_DEL}")
        delay(KEY_GAP_MILLIS)
    }

    /** Submits from this field: its Enter is pressed only once it has the focus. */
    private suspend fun submit(service: PhoneService, node: AccessibilityNodeInfo, at: PhonePoint?, pkg: String?): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) connect(service, node, at, pkg) else focus(node, at, service)
        return submit(service, node, pkg)
    }

    private suspend fun submit(service: PhoneService, node: AccessibilityNodeInfo?, pkg: String?): String {
        delay(SUBMIT_GAP_MILLIS)
        return if (submitFocused(service, node, pkg)) " and submitted" else "; the keyboard has no action to submit with: tap the button that sends"
    }

    private suspend fun submitFocused(service: PhoneService, node: AccessibilityNodeInfo?, expectedPackage: String?): Boolean {
        if (node?.performAction(AccessibilityAction.ACTION_IME_ENTER.id) == true) return true
        if (PhoneImeBridge.submit(service, expectedPackage)) return true
        return shizuku.input("keyevent ${KeyEvent.KEYCODE_ENTER}")
    }

    /** A field that shows the beginning of its text alone ([PhoneTyping.cut]) is selected whole by its keys, not by what it shows. */
    private suspend fun selectAll(service: PhoneService, node: AccessibilityNodeInfo?, expectedPackage: String?): Boolean =
        (node != null && !PhoneTyping.cut(heldBy(node)) && selectNodeText(node).also { if (it) selectedSoon(node) }) ||
            PhoneImeBridge.sendKey(service, KeyEvent.KEYCODE_A, expectedPackage, KeyEvent.META_CTRL_ON) ||
            shizuku.input("keycombination KEYCODE_CTRL_LEFT KEYCODE_A")

    /** A page selects some time after it was asked to: what is typed next must find the selection there (#94). */
    private suspend fun selectedSoon(node: AccessibilityNodeInfo) {
        val began = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() - began < ARRIVE_MILLIS && node.refresh() && node.textSelectionStart == node.textSelectionEnd) delay(POLL_MILLIS)
    }

    private fun selectNodeText(node: AccessibilityNodeInfo): Boolean {
        val length = heldBy(node).length
        if (length <= 0) return false
        val args = Bundle().apply { putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0); putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, length) }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args)
    }

    private fun keyCode(key: PhoneKey): Int = when (key) {
        PhoneKey.Enter -> KeyEvent.KEYCODE_ENTER; PhoneKey.Tab -> KeyEvent.KEYCODE_TAB; PhoneKey.Escape -> KeyEvent.KEYCODE_ESCAPE
        PhoneKey.Backspace -> KeyEvent.KEYCODE_DEL; PhoneKey.Up -> KeyEvent.KEYCODE_DPAD_UP; PhoneKey.Down -> KeyEvent.KEYCODE_DPAD_DOWN
        PhoneKey.Left -> KeyEvent.KEYCODE_DPAD_LEFT; PhoneKey.Right -> KeyEvent.KEYCODE_DPAD_RIGHT; else -> KeyEvent.KEYCODE_UNKNOWN
    }

    private companion object {
        const val EXTRA_CHROME_ROLE = "AccessibilityNodeInfo.chromeRole"
        const val TRIES = 2
        const val MAX_TOLD = 120
        const val POLL_MILLIS = 10L

        /** Chrome and Compose show a new text 10 to 140 ms after they took it. */
        const val ARRIVE_MILLIS = 400L
        const val LATE_MILLIS = 1_000L

        /** Chrome takes some three seconds for a text of a thousand lines. */
        const val BUSY_MILLIS = 8_000L

        /** Chrome connects a field some 30 ms after it got the focus. */
        const val FOCUS_MILLIS = 450L
        const val HAD_FOCUS_MILLIS = 150L
        const val KEY_GAP_MILLIS = 30L
        const val SUBMIT_GAP_MILLIS = 80L
    }
}
