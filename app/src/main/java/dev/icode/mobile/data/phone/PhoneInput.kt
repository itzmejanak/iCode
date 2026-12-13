package dev.icode.mobile.data.phone

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.inputmethod.EditorInfo
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhoneSwipes
import kotlinx.coroutines.delay

/**
 * Reliable text input and keyboard-key delivery across native fields and web inputs/contenteditable
 * editors (docs/voice-and-phone-control.md):
 * 1. Focuses the target node before typing when needed.
 * 2. Prefers verified `ACTION_SET_TEXT` on native inputs, and Android 13+ (API 33+)
 *    `AccessibilityService.InputMethod` (`AccessibilityInputConnection.commitText`) for Unicode,
 *    multiline, `contenteditable`, and JS-framework inputs without Shizuku or clipboard side effects.
 * 3. Falls back cleanly to Shizuku clear-then-type (ASCII) or API 30-32 paste when needed.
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
    ): String {
        val before = currentText(node)
        ensureFocused(service, node, x, y, inWeb)
        val expected = if (act.replace) act.text else before + act.text

        var typed = false
        // On web inputs (contenteditable, React/Vue controlled fields), real IME commitText fires
        // DOM beforeinput/input events reliably; try ACTION_SET_TEXT first on native inputs or API < 33.
        if (inWeb && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            typed = commitViaIme(service, node, act.text, act.replace, before)
        }
        if (!typed) {
            typed = setTextVerified(node, expected, password = node.isPassword)
        }
        if (!typed && !inWeb && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            typed = commitViaIme(service, node, act.text, act.replace, before)
        }
        if (!typed && act.text.all { it.code in PRINTABLE }) {
            typed = typeViaShizuku(service, node, x, y, act.text, act.replace)
        }
        if (!typed && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            typed = pasteViaClipboardLegacy(service, node, act.text, act.replace, before)
        }
        if (!typed) throw PhoneException("This field refused the text")
        return finishType(service, node, act.submit)
    }

    /** Types into whichever input currently holds focus (works for unsemantic/canvas web editors). */
    suspend fun typeFocused(service: PhoneService, text: String, replace: Boolean, submit: Boolean): String {
        val focused = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null) {
            val rect = android.graphics.Rect().also(focused::getBoundsInScreen)
            val before = currentText(focused)
            var typed = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                typed = commitViaIme(service, focused, text, replace, before)
            }
            if (!typed) {
                val expected = if (replace) text else before + text
                typed = setTextVerified(focused, expected, password = focused.isPassword)
            }
            if (!typed && text.all { it.code in PRINTABLE }) {
                typed = typeViaShizuku(service, focused, rect.centerX(), rect.centerY(), text, replace)
            }
            if (!typed && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                typed = pasteViaClipboardLegacy(service, focused, text, replace, before)
            }
            if (!typed) throw PhoneException("The focused field refused the text")
            return finishType(service, focused, submit)
        }
        var typed = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            typed = commitViaIme(service, node = null, text = text, replace = replace, before = "")
        }
        if (!typed && text.all { it.code in PRINTABLE }) {
            if (replace) clearViaShizuku()
            typed = shizuku.input("text ${PhoneSwipes.inputText(text)}")
        }
        if (!typed) throw PhoneException("No focused field accepted the text: tap the input first")
        return finishType(service, node = null, submit = submit)
    }

    /** Sends an editor or browser keyboard key (Enter, Tab, Escape, Backspace, shortcuts, arrows). */
    suspend fun pressKey(service: PhoneService, key: PhoneKey): String {
        val focused = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val ok = when (key) {
            PhoneKey.Enter -> submitFocused(service, focused)
            PhoneKey.SelectAll -> selectAll(service, focused)
            PhoneKey.Copy -> focused?.performAction(AccessibilityNodeInfo.ACTION_COPY) == true ||
                sendImeChord(service, KeyEvent.KEYCODE_C, KeyEvent.META_CTRL_ON) ||
                shizuku.input("keycombination KEYCODE_CTRL_LEFT KEYCODE_C")
            PhoneKey.Paste -> focused?.performAction(AccessibilityNodeInfo.ACTION_PASTE) == true ||
                sendImeChord(service, KeyEvent.KEYCODE_V, KeyEvent.META_CTRL_ON) ||
                shizuku.input("keycombination KEYCODE_CTRL_LEFT KEYCODE_V")
            PhoneKey.Refresh -> sendImeChord(service, KeyEvent.KEYCODE_R, KeyEvent.META_CTRL_ON) ||
                shizuku.input("keycombination KEYCODE_CTRL_LEFT KEYCODE_R")
            PhoneKey.AddressBar -> sendImeChord(service, KeyEvent.KEYCODE_L, KeyEvent.META_CTRL_ON) ||
                shizuku.input("keycombination KEYCODE_CTRL_LEFT KEYCODE_L")
            else -> {
                val code = keyCode(key)
                sendImeKey(service, code) || shizuku.input("keyevent $code")
            }
        }
        if (!ok) {
            throw PhoneException("Could not press ${key.word} without an active input field or Shizuku")
        }
        return "Pressed ${key.word}"
    }

    private suspend fun ensureFocused(service: PhoneService, node: AccessibilityNodeInfo, x: Int, y: Int, inWeb: Boolean) {
        if (node.isFocused) return
        val focused = (!inWeb && node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)) ||
            (!inWeb && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) ||
            (x > 0 || y > 0) && gestures.tap(service, x, y)
        if (focused) {
            delay(FOCUS_GAP_MILLIS)
            node.refresh()
        }
    }

    private fun setTextVerified(node: AccessibilityNodeInfo, expected: String, password: Boolean): Boolean {
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, expected) }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
        if (password || expected.isEmpty()) return true
        node.refresh()
        val after = currentText(node)
        // Treat as accepted when node exposes updated text (or hides value internally like some web fields).
        return after == expected || after.contains(expected)
    }

    private suspend fun commitViaIme(
        service: PhoneService,
        node: AccessibilityNodeInfo?,
        text: String,
        replace: Boolean,
        before: String,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val connection = service.inputMethod?.currentInputConnection ?: return false
        if (replace) {
            selectAll(service, node)
            delay(KEY_GAP_MILLIS)
            connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
            connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
            if (before.isNotEmpty()) connection.deleteSurroundingText(before.length + 16, before.length + 16)
            delay(KEY_GAP_MILLIS)
        }
        connection.commitText(text, 1, null)
        return true
    }

    private suspend fun typeViaShizuku(
        service: PhoneService,
        node: AccessibilityNodeInfo,
        x: Int,
        y: Int,
        text: String,
        replace: Boolean,
    ): Boolean {
        if (!node.isFocused && (x > 0 || y > 0)) {
            gestures.tap(service, x, y)
            delay(FOCUS_GAP_MILLIS)
        }
        if (replace) clearViaShizuku(node)
        return shizuku.input("text ${PhoneSwipes.inputText(text)}")
    }

    private suspend fun clearViaShizuku(node: AccessibilityNodeInfo? = null) {
        val selected = node?.let { selectNodeText(it) } == true ||
            shizuku.input("keycombination KEYCODE_CTRL_LEFT KEYCODE_A")
        if (selected) {
            delay(KEY_GAP_MILLIS)
            shizuku.input("keyevent ${KeyEvent.KEYCODE_DEL}")
            delay(KEY_GAP_MILLIS)
        }
    }

    private fun pasteViaClipboardLegacy(
        service: PhoneService,
        node: AccessibilityNodeInfo,
        text: String,
        replace: Boolean,
        before: String,
    ): Boolean {
        val manager = service.getSystemService(ClipboardManager::class.java) ?: return false
        if (replace && before.isNotEmpty()) selectNodeText(node)
        return runCatching {
            manager.setPrimaryClip(ClipData.newPlainText("iCode", text))
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }.getOrDefault(false)
    }

    private suspend fun finishType(service: PhoneService, node: AccessibilityNodeInfo?, submit: Boolean): String {
        if (!submit) return "Typed"
        delay(SUBMIT_GAP_MILLIS)
        return if (submitFocused(service, node)) {
            "Typed and submitted"
        } else {
            "Typed; the keyboard has no action to submit with: tap the button that sends"
        }
    }

    private suspend fun submitFocused(service: PhoneService, node: AccessibilityNodeInfo?): Boolean {
        if (node?.performAction(AccessibilityAction.ACTION_IME_ENTER.id) == true) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            service.inputMethod?.currentInputConnection?.let { conn ->
                val action = service.inputMethod?.currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: 0
                if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
                    conn.performEditorAction(action)
                    return true
                }
                if (sendImeKey(service, KeyEvent.KEYCODE_ENTER)) return true
            }
        }
        return shizuku.input("keyevent ${KeyEvent.KEYCODE_ENTER}")
    }

    private suspend fun selectAll(service: PhoneService, node: AccessibilityNodeInfo?): Boolean =
        (node != null && selectNodeText(node)) ||
            sendImeChord(service, KeyEvent.KEYCODE_A, KeyEvent.META_CTRL_ON) ||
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

    private fun sendImeKey(service: PhoneService, keyCode: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val conn = service.inputMethod?.currentInputConnection ?: return false
        val now = SystemClock.uptimeMillis()
        conn.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        conn.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        return true
    }

    private fun sendImeChord(service: PhoneService, keyCode: Int, meta: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val conn = service.inputMethod?.currentInputConnection ?: return false
        val now = SystemClock.uptimeMillis()
        conn.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, meta))
        conn.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, meta))
        return true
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

    private companion object {
        val PRINTABLE = 0x20..0x7e
        const val FOCUS_GAP_MILLIS = 120L
        const val KEY_GAP_MILLIS = 40L
        const val SUBMIT_GAP_MILLIS = 100L
    }
}
