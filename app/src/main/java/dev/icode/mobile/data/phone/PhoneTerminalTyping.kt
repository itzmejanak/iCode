package dev.icode.mobile.data.phone

import android.graphics.Rect
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhoneNode
import dev.icode.mobile.domain.phone.PhoneSwipes
import dev.icode.mobile.domain.phone.PhoneTerminal
import dev.icode.mobile.domain.phone.ShizukuState
import kotlinx.coroutines.delay

/** Text for terminal emulators, which draw their own screen and take keys, not text (#53, #58). */
internal object PhoneTerminalTyping {
    /**
     * Terminal-safe delivery: never sends `Ctrl+A`+`DEL`, wakes the terminal's `InputConnection`
     * with a physical tap when needed, verifies delivery against `contentDescription` when
     * observable, falls back to virtual-keyboard `KeyEvent`s and Shizuku, and fails honestly.
     */
    suspend fun type(
        service: PhoneService,
        gestures: PhoneGestures,
        shizuku: ShizukuShell,
        node: AccessibilityNodeInfo?,
        x: Int,
        y: Int,
        text: String,
        pkg: String?,
    ) {
        var conn = PhoneImeBridge.waitForConnection(service, pkg, timeoutMillis = INITIAL_IME_WAIT_MILLIS, allowNullInputType = true)
        if ((conn == null || node?.isFocused != true) && (x > 0 || y > 0)) {
            gestures.tap(service, x, y)
            conn = PhoneImeBridge.waitForConnection(service, pkg, timeoutMillis = TAP_IME_WAIT_MILLIS, allowNullInputType = true)
            node?.refresh()
        }
        val beforeDesc = node?.contentDescription?.toString()
        val verifiable = node != null && !beforeDesc.isNullOrBlank() && !PhoneTerminal.looksLikeSecretPrompt(beforeDesc)

        var delivered = false
        if (conn != null) {
            val imeWrote = if (service.imeInputType == InputType.TYPE_NULL && isAsciiLines(text)) {
                PhoneImeBridge.sendKeyChars(service, pkg, text, allowNullInputType = true)
            } else {
                PhoneImeBridge.commitLines(service, pkg, text, allowNullInputType = true, sendNewlinesAsEnter = true)
            }
            if (imeWrote) {
                if (verifiable) waitForDescChange(node, beforeDesc)
                return
            }
        }
        if (isAsciiLines(text) && shizuku.state() == ShizukuState.Ready) {
            if (node?.isFocused != true && (x > 0 || y > 0)) { gestures.tap(service, x, y); delay(FOCUS_GAP_MILLIS) }
            if (sendLinesViaShizuku(shizuku, text)) delivered = !verifiable || waitForDescChange(node, beforeDesc)
        }
        if (!delivered) {
            val detail = if (shizuku.state() != ShizukuState.Ready) "no active terminal input connection accepted it and Shizuku is not enabled"
            else "neither the terminal's input connection nor Shizuku changed the prompt"
            throw PhoneException("This terminal view did not accept text ($detail). Tap the terminal first or use phone_hand_over.")
        }
    }

    suspend fun sendLinesViaShizuku(shizuku: ShizukuShell, text: String): Boolean {
        val parts = mutableListOf<String>()
        val lines = PhoneTerminal.splitLines(text)
        lines.forEachIndexed { lineIdx, line ->
            val segments = line.split('\t')
            segments.forEachIndexed { segIdx, seg ->
                if (seg.isNotEmpty()) parts += "input text ${PhoneSwipes.inputText(seg)}"
                if (segIdx < segments.lastIndex) parts += "input keyevent ${KeyEvent.KEYCODE_TAB}"
            }
            if (lineIdx < lines.lastIndex) parts += "input keyevent ${KeyEvent.KEYCODE_ENTER}"
        }
        if (parts.isEmpty()) return true
        return shizuku.run(parts.joinToString(" && "))?.ok == true
    }

    fun looksLike(node: AccessibilityNodeInfo, pkg: String?, imeNullInputType: Boolean = false): Boolean {
        val rect = Rect().also(node::getBoundsInScreen)
        val phoneNode = PhoneNode(
            className = node.className?.toString().orEmpty(), text = node.text?.toString(),
            description = node.contentDescription?.toString(), viewId = node.viewIdResourceName,
            bounds = PhoneBounds(rect.left, rect.top, rect.right, rect.bottom),
            editable = node.isEditable, enabled = node.isEnabled, focusable = node.isFocusable, focused = node.isFocused,
            supportsSetText = node.actionList.orEmpty().any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }, visible = node.isVisibleToUser,
        )
        return PhoneTerminal.isTerminalNode(phoneNode, pkg.orEmpty(), imeNullInputType = imeNullInputType)
    }

    fun isAsciiLines(text: String): Boolean = !text.contains("%s") && text.all { it == '\n' || it == '\r' || it == '\t' || it.code in PRINTABLE }

    private suspend fun waitForDescChange(node: AccessibilityNodeInfo?, beforeDesc: String?): Boolean {
        if (node == null) return true
        val deadline = SystemClock.uptimeMillis() + VERIFY_DESC_MILLIS
        while (true) {
            delay(VERIFY_POLL_MILLIS)
            if (node.refresh() && node.contentDescription?.toString() != beforeDesc) return true
            if (SystemClock.uptimeMillis() >= deadline) return false
        }
    }

    private val PRINTABLE = 0x20..0x7e
    private const val FOCUS_GAP_MILLIS = 120L
    private const val INITIAL_IME_WAIT_MILLIS = 200L
    private const val TAP_IME_WAIT_MILLIS = 650L
    private const val VERIFY_DESC_MILLIS = 300L
    private const val VERIFY_POLL_MILLIS = 40L
}
