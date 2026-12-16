package dev.icode.mobile.data.phone

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhoneKey
import kotlinx.coroutines.delay

/**
 * Reliable text input and keyboard-key delivery across native fields, web inputs/contenteditable
 * editors, and custom canvas terminal emulators. Suppresses the soft keyboard during hands-off
 * typing (#60) and guards against double-delivery or dropped characters across async IME sessions (#58).
 */
internal class PhoneInput(
    private val gestures: PhoneGestures,
    private val shizuku: ShizukuShell,
) {
    suspend fun typeIntoNode(
        service: PhoneService,
        node: AccessibilityNodeInfo,
        x: Int,
        y: Int,
        act: PhoneAct.Type,
        inWeb: Boolean,
        isTerminal: Boolean = false,
        targetPackage: String? = null,
    ): String = service.withKeyboardSuppressed {
        val pkg = targetPackage?.takeIf { it.isNotBlank() } ?: node.packageName?.toString()
        if (isTerminal || PhoneImeBridge.looksLikeTerminalNode(node, pkg)) {
            PhoneImeBridge.typeIntoTerminal(service, gestures, shizuku, node, x, y, act.text, pkg)
            return@withKeyboardSuppressed finishType(service, node, act.submit, pkg)
        }
        val before = currentText(node)
        val typed = deliverToNode(service, node, x, y, act.text, act.replace, before, inWeb, pkg, focusOnFallback = true)
        if (!typed) throw PhoneException("This field refused the text")
        if (act.submit && !node.isFocused && !node.performAction(AccessibilityAction.ACTION_IME_ENTER.id)) {
            ensureFocused(service, node, x, y, inWeb, pkg)
            return@withKeyboardSuppressed finishType(service, node, submit = true, expectedPackage = pkg)
        }
        finishType(service, node, act.submit, pkg)
    }

    /** Types into whichever input or terminal currently holds focus. */
    suspend fun typeFocused(
        service: PhoneService,
        text: String,
        replace: Boolean,
        submit: Boolean,
        targetPackage: String? = null,
    ): String = service.withKeyboardSuppressed {
        val focused = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null) {
            val rect = Rect().also(focused::getBoundsInScreen)
            val pkg = targetPackage?.takeIf { it.isNotBlank() } ?: focused.packageName?.toString()
            if (PhoneImeBridge.looksLikeTerminalNode(focused, pkg)) {
                PhoneImeBridge.typeIntoTerminal(service, gestures, shizuku, focused, rect.centerX(), rect.centerY(), text, pkg)
                return@withKeyboardSuppressed finishType(service, focused, submit, pkg)
            }
            val before = currentText(focused)
            val typed = deliverToNode(service, focused, rect.centerX(), rect.centerY(), text, replace, before, inWeb = false, pkg, focusOnFallback = false)
            if (!typed) throw PhoneException("The focused field refused the text")
            return@withKeyboardSuppressed finishType(service, focused, submit, pkg)
        }
        var typed = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            typed = commitViaIme(service, node = null, text = text, replace = replace, before = "", expectedPackage = targetPackage)
        }
        if (!typed && PhoneImeBridge.isAsciiLines(text)) {
            if (replace) clearViaShizuku()
            typed = PhoneImeBridge.sendLinesViaShizuku(shizuku, text)
        }
        if (!typed) throw PhoneException("No focused field accepted the text: tap the input first")
        finishType(service, node = null, submit = submit, expectedPackage = targetPackage)
    }

    private suspend fun deliverToNode(
        service: PhoneService, node: AccessibilityNodeInfo, x: Int, y: Int,
        text: String, replace: Boolean, before: String, inWeb: Boolean, pkg: String?, focusOnFallback: Boolean,
    ): Boolean {
        val expected = if (replace) text else before + text
        val supportsSetText = node.actionList.orEmpty().any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
        // Web multiline / contenteditable nodes mutate DOM text without firing JS input events on ACTION_SET_TEXT:
        // route them directly through AccessibilityService.InputMethod (#58).
        val allowSetText = supportsSetText && '\n' !in expected && !(inWeb && node.isMultiLine)
        // Fast, keyboard-free path: verified ACTION_SET_TEXT handles native EditTexts AND standard HTML
        // inputs without autofill churn. Re-check arrival before each fallback so async commits never double-type (#58).
        if (allowSetText && setTextVerified(node, expected, password = node.isPassword)) return true
        if (allowSetText && textArrived(node, before, text, replace)) return true
        if (focusOnFallback) ensureFocused(service, node, x, y, inWeb, pkg)
        if (inWeb && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && commitViaIme(service, node, text, replace, before, pkg)) return true
        if (allowSetText && !textArrived(node, before, text, replace) && setTextVerified(node, expected, password = node.isPassword)) return true
        if (!inWeb && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !textArrived(node, before, text, replace)) {
            if (commitViaIme(service, node, text, replace, before, pkg)) return true
        }
        if (PhoneImeBridge.isAsciiLines(text) && !textArrived(node, before, text, replace)) {
            if (typeViaShizuku(service, node, x, y, text, replace)) return true
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && !textArrived(node, before, text, replace)) {
            if (pasteViaClipboardLegacy(service, node, text, replace, before)) return true
        }
        return textArrived(node, before, text, replace)
    }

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

    private suspend fun ensureFocused(service: PhoneService, node: AccessibilityNodeInfo, x: Int, y: Int, inWeb: Boolean, pkg: String?) {
        if (node.isFocused && (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || PhoneImeBridge.readActiveConnection(service, pkg) != null)) return
        val focused = (!inWeb && node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)) ||
            (!inWeb && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) ||
            (x > 0 || y > 0) && gestures.tap(service, x, y)
        if (focused) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                PhoneImeBridge.waitForConnection(service, pkg, timeoutMillis = FOCUS_IME_WAIT_MILLIS)
            } else {
                delay(FOCUS_GAP_MILLIS)
            }
            node.refresh()
        }
    }

    private suspend fun setTextVerified(node: AccessibilityNodeInfo, expected: String, password: Boolean): Boolean {
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, expected) }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
        if (password || expected.isEmpty()) return true
        // Compose / Chromium commit ACTION_SET_TEXT asynchronously (~10–140 ms).
        for (waitMs in VERIFY_POLL_STEPS) {
            if (waitMs > 0L) delay(waitMs)
            if (!node.refresh()) continue
            if (matchesExpected(currentText(node), expected)) return true
        }
        return false
    }

    private suspend fun commitViaIme(
        service: PhoneService,
        node: AccessibilityNodeInfo?,
        text: String,
        replace: Boolean,
        before: String,
        expectedPackage: String?,
    ): Boolean {
        PhoneImeBridge.waitForConnection(service, expectedPackage) ?: return false
        val liveBefore = node?.takeIf { it.refresh() }?.let(::currentText) ?: before
        val needsClear = replace && (node == null || node.isPassword || liveBefore.isNotEmpty())
        if (needsClear) {
            val selected = node != null && liveBefore.isNotEmpty() && selectNodeText(node)
            PhoneImeBridge.clearViaInputConnection(service, expectedPackage, alreadySelected = selected, surroundingHint = liveBefore.length)
            delay(KEY_GAP_MILLIS)
            if (node != null && !node.isPassword && node.refresh() && currentText(node).isNotEmpty()) {
                selectAll(service, node, expectedPackage)
                delay(KEY_GAP_MILLIS)
                PhoneImeBridge.sendKey(service, KeyEvent.KEYCODE_DEL, expectedPackage, allowNullInputType = false)
                delay(KEY_GAP_MILLIS)
            }
        }
        if (!PhoneImeBridge.commitLines(service, expectedPackage, text, allowNullInputType = false)) return false
        if (node == null || node.isPassword || text.isEmpty()) return true
        for (waitMs in VERIFY_POLL_STEPS) {
            if (waitMs > 0L) delay(waitMs)
            if (textArrived(node, liveBefore, text, replace)) return true
        }
        return false
    }

    private suspend fun typeViaShizuku(service: PhoneService, node: AccessibilityNodeInfo, x: Int, y: Int, text: String, replace: Boolean): Boolean {
        if (!node.isFocused && (x > 0 || y > 0)) {
            gestures.tap(service, x, y)
            delay(FOCUS_GAP_MILLIS)
        }
        if (replace && (!node.refresh() || currentText(node).isNotEmpty())) clearViaShizuku(node)
        return PhoneImeBridge.sendLinesViaShizuku(shizuku, text)
    }

    private suspend fun clearViaShizuku(node: AccessibilityNodeInfo? = null) {
        val selected = node?.let { selectNodeText(it) } == true || shizuku.input("keycombination KEYCODE_CTRL_LEFT KEYCODE_A")
        if (selected) {
            delay(KEY_GAP_MILLIS)
            shizuku.input("keyevent ${KeyEvent.KEYCODE_DEL}")
            delay(KEY_GAP_MILLIS)
        }
    }

    private fun pasteViaClipboardLegacy(service: PhoneService, node: AccessibilityNodeInfo, text: String, replace: Boolean, before: String): Boolean {
        val manager = service.getSystemService(ClipboardManager::class.java) ?: return false
        if (replace && before.isNotEmpty()) selectNodeText(node)
        return runCatching {
            manager.setPrimaryClip(ClipData.newPlainText("iCode", text))
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }.getOrDefault(false)
    }

    private suspend fun finishType(service: PhoneService, node: AccessibilityNodeInfo?, submit: Boolean, expectedPackage: String?): String {
        if (!submit) return "Typed"
        delay(SUBMIT_GAP_MILLIS)
        return if (submitFocused(service, node, expectedPackage)) {
            "Typed and submitted"
        } else {
            "Typed; the keyboard has no action to submit with: tap the button that sends"
        }
    }

    private suspend fun submitFocused(service: PhoneService, node: AccessibilityNodeInfo?, expectedPackage: String?): Boolean {
        if (node?.performAction(AccessibilityAction.ACTION_IME_ENTER.id) == true) return true
        if (PhoneImeBridge.submit(service, expectedPackage)) return true
        return shizuku.input("keyevent ${KeyEvent.KEYCODE_ENTER}")
    }

    private suspend fun selectAll(service: PhoneService, node: AccessibilityNodeInfo?, expectedPackage: String?): Boolean =
        (node != null && selectNodeText(node)) ||
            PhoneImeBridge.sendKey(service, KeyEvent.KEYCODE_A, expectedPackage, KeyEvent.META_CTRL_ON) ||
            shizuku.input("keycombination KEYCODE_CTRL_LEFT KEYCODE_A")

    private fun selectNodeText(node: AccessibilityNodeInfo): Boolean {
        val length = currentText(node).length
        if (length <= 0) return false
        val args = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, length)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args)
    }

    private fun textArrived(node: AccessibilityNodeInfo, before: String, text: String, replace: Boolean): Boolean {
        if (node.isPassword || !node.refresh()) return false
        return matchesDelivery(currentText(node), before, text, replace)
    }

    private fun currentText(node: AccessibilityNodeInfo): String =
        node.text?.toString()?.takeUnless { node.isShowingHintText }.orEmpty()

    private fun keyCode(key: PhoneKey): Int = when (key) {
        PhoneKey.Enter -> KeyEvent.KEYCODE_ENTER
        PhoneKey.Tab -> KeyEvent.KEYCODE_TAB
        PhoneKey.Escape -> KeyEvent.KEYCODE_ESCAPE
        PhoneKey.Backspace -> KeyEvent.KEYCODE_DEL
        PhoneKey.Up -> KeyEvent.KEYCODE_DPAD_UP
        PhoneKey.Down -> KeyEvent.KEYCODE_DPAD_DOWN
        PhoneKey.Left -> KeyEvent.KEYCODE_DPAD_LEFT
        PhoneKey.Right -> KeyEvent.KEYCODE_DPAD_RIGHT
        else -> KeyEvent.KEYCODE_UNKNOWN
    }

    internal companion object {
        private const val FOCUS_GAP_MILLIS = 100L
        private const val FOCUS_IME_WAIT_MILLIS = 220L
        private const val KEY_GAP_MILLIS = 30L
        private const val SUBMIT_GAP_MILLIS = 80L
        private val VERIFY_POLL_STEPS = longArrayOf(0L, 20L, 35L, 50L, 55L)

        internal fun matchesExpected(after: String, expected: String): Boolean =
            after == expected || after.trim() == expected.trim()

        internal fun matchesDelivery(after: String, before: String, text: String, replace: Boolean): Boolean {
            val expected = if (replace) text else before + text
            if (matchesExpected(after, expected)) return true
            if (after == before) return false
            val probe = text.lineSequence().lastOrNull { it.isNotBlank() }?.trim()?.take(24).orEmpty()
            if (probe.isEmpty()) return true
            return if (replace) after.contains(probe) else after.length >= before.length + probe.length && after.contains(probe)
        }
    }
}
