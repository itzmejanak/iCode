package dev.icode.mobile.data.phone

import android.accessibilityservice.InputMethod.AccessibilityInputConnection
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhoneNode
import dev.icode.mobile.domain.phone.PhoneSwipes
import dev.icode.mobile.domain.phone.PhoneTerminal
import dev.icode.mobile.domain.phone.ShizukuState
import kotlinx.coroutines.delay

/**
 * Validated Android 13+ (API 33+) `AccessibilityService.InputMethod` bridge and verified
 * terminal-emulator text delivery. Rejects stale connections still bound to iCode's own floating
 * panel or another app so input calls never succeed vacuously against the wrong window.
 */
internal object PhoneImeBridge {
    /** Returns the active connection only when input has started for [expectedPackage] (never iCode itself). */
    fun activeConnection(service: PhoneService, expectedPackage: String?): AccessibilityInputConnection? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val im = service.inputMethod ?: return null
        if (!im.currentInputStarted) return null
        val info = im.currentInputEditorInfo ?: return null
        val editorPkg = info.packageName.orEmpty()
        if (editorPkg == service.packageName) return null
        if (!expectedPackage.isNullOrBlank() && editorPkg.isNotEmpty() && editorPkg != expectedPackage) return null
        return im.currentInputConnection
    }

    /** Polls briefly for Android's async `startInput` after a focus change or panel dismiss. */
    suspend fun waitForConnection(
        service: PhoneService,
        expectedPackage: String?,
        timeoutMillis: Long = WAIT_MILLIS,
    ): AccessibilityInputConnection? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val deadline = SystemClock.uptimeMillis() + timeoutMillis
        while (true) {
            activeConnection(service, expectedPackage)?.let { return it }
            if (SystemClock.uptimeMillis() >= deadline) return null
            delay(POLL_MILLIS)
        }
    }

    /** Commits [text] line-by-line, turning embedded newlines into real Enter key events. */
    suspend fun commitLines(connection: AccessibilityInputConnection, text: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val lines = PhoneTerminal.splitLines(text)
        lines.forEachIndexed { index, line ->
            if (line.isNotEmpty()) connection.commitText(line, 1, null)
            if (index < lines.lastIndex) {
                delay(LINE_GAP_MILLIS)
                sendKey(connection, KeyEvent.KEYCODE_ENTER)
                delay(LINE_GAP_MILLIS)
            }
        }
    }

    /** Translates printable ASCII + newlines into virtual-keyboard `KeyEvent`s for key-only views. */
    fun sendKeyChars(connection: AccessibilityInputConnection, text: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || text.isEmpty()) return false
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        if (!normalized.all { it == '\n' || it.code in PRINTABLE }) return false
        val events = runCatching {
            KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(normalized.toCharArray())
        }.getOrNull() ?: return false
        if (events.isEmpty()) return false
        events.forEach { connection.sendKeyEvent(it) }
        return true
    }

    /** Submits via editor action (when advertised) or Enter key event on a validated connection. */
    fun submit(service: PhoneService, expectedPackage: String?): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val conn = activeConnection(service, expectedPackage) ?: return false
        val action = service.inputMethod?.currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: 0
        if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            conn.performEditorAction(action)
            return true
        }
        sendKey(conn, KeyEvent.KEYCODE_ENTER)
        return true
    }

    fun sendKey(service: PhoneService, keyCode: Int, expectedPackage: String? = null, meta: Int = 0): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val conn = activeConnection(service, expectedPackage) ?: return false
        sendKey(conn, keyCode, meta)
        return true
    }

    fun sendKey(connection: AccessibilityInputConnection, keyCode: Int, meta: Int = 0) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val now = SystemClock.uptimeMillis()
        connection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, meta))
        connection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, meta))
    }

    /**
     * Terminal-safe delivery: never sends `Ctrl+A`+`DEL`, wakes the terminal's `InputConnection`
     * with a physical tap when needed, verifies delivery against `contentDescription` when
     * observable, falls back to virtual-keyboard `KeyEvent`s and Shizuku, and fails honestly.
     */
    suspend fun typeIntoTerminal(
        service: PhoneService,
        gestures: PhoneGestures,
        shizuku: ShizukuShell,
        node: AccessibilityNodeInfo?,
        x: Int,
        y: Int,
        text: String,
        pkg: String?,
    ) {
        var conn = waitForConnection(service, pkg, timeoutMillis = INITIAL_IME_WAIT_MILLIS)
        if ((conn == null || node?.isFocused != true) && (x > 0 || y > 0)) {
            gestures.tap(service, x, y)
            conn = waitForConnection(service, pkg, timeoutMillis = TAP_IME_WAIT_MILLIS)
            node?.refresh()
        }
        val beforeDesc = node?.contentDescription?.toString()
        val verifiable = node != null && !beforeDesc.isNullOrBlank() && !PhoneTerminal.looksLikeSecretPrompt(beforeDesc)

        var delivered = false
        if (conn != null) {
            commitLines(conn, text)
            delivered = !verifiable || waitForDescChange(node, beforeDesc)
            if (!delivered && isAsciiLines(text) && sendKeyChars(conn, text)) {
                delivered = waitForDescChange(node, beforeDesc)
            }
        }
        if (!delivered && isAsciiLines(text) && shizuku.state() == ShizukuState.Ready) {
            if (node?.isFocused != true && (x > 0 || y > 0)) {
                gestures.tap(service, x, y)
                delay(FOCUS_GAP_MILLIS)
            }
            if (sendLinesViaShizuku(shizuku, text)) {
                delivered = !verifiable || waitForDescChange(node, beforeDesc)
            }
        }
        if (!delivered) {
            val detail = if (shizuku.state() != ShizukuState.Ready) {
                "no active terminal input connection accepted it and Shizuku is not enabled"
            } else {
                "neither the terminal's input connection nor Shizuku changed the prompt"
            }
            throw PhoneException("This terminal view did not accept text ($detail). Tap the terminal first or use phone_hand_over.")
        }
    }

    suspend fun sendLinesViaShizuku(shizuku: ShizukuShell, text: String): Boolean {
        val lines = PhoneTerminal.splitLines(text)
        for ((index, line) in lines.withIndex()) {
            if (line.isNotEmpty() && !shizuku.input("text ${PhoneSwipes.inputText(line)}")) return false
            if (index < lines.lastIndex) {
                delay(LINE_GAP_MILLIS)
                if (!shizuku.input("keyevent ${KeyEvent.KEYCODE_ENTER}")) return false
                delay(LINE_GAP_MILLIS)
            }
        }
        return true
    }

    fun looksLikeTerminalNode(node: AccessibilityNodeInfo, pkg: String?): Boolean {
        val rect = Rect().also(node::getBoundsInScreen)
        val phoneNode = PhoneNode(
            className = node.className?.toString().orEmpty(),
            text = node.text?.toString(),
            description = node.contentDescription?.toString(),
            viewId = node.viewIdResourceName,
            bounds = PhoneBounds(rect.left, rect.top, rect.right, rect.bottom),
            editable = node.isEditable,
            enabled = node.isEnabled,
            focusable = node.isFocusable,
            focused = node.isFocused,
            supportsSetText = node.actionList.orEmpty().any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT },
            visible = node.isVisibleToUser,
        )
        return PhoneTerminal.isTerminalNode(phoneNode, pkg.orEmpty())
    }

    fun isAsciiLines(text: String): Boolean = text.all { it == '\n' || it == '\r' || it.code in PRINTABLE }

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
    private const val POLL_MILLIS = 40L
    private const val WAIT_MILLIS = 240L
    private const val LINE_GAP_MILLIS = 30L
    private const val FOCUS_GAP_MILLIS = 120L
    private const val INITIAL_IME_WAIT_MILLIS = 200L
    private const val TAP_IME_WAIT_MILLIS = 650L
    private const val VERIFY_DESC_MILLIS = 200L
    private const val VERIFY_POLL_MILLIS = 40L
}
