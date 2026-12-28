package dev.icode.mobile.data.phone

import android.accessibilityservice.InputMethod.AccessibilityInputConnection
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.text.InputType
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Main-thread-safe Android 13+ (API 33+) `AccessibilityService.InputMethod` bridge and verified
 * terminal-emulator text delivery (#58). Validates target package, rejects dummy `TYPE_NULL`
 * window sessions for normal fields, lets rapid `onStartInput` bounces settle, and keeps all
 * `AccessibilityInputConnection` operations ordered on the service main thread.
 */
internal object PhoneImeBridge {
    /** Main-thread validated lookup of the active `AccessibilityInputConnection`. */
    suspend fun readActiveConnection(
        service: PhoneService,
        expectedPackage: String?,
        allowNullInputType: Boolean = false,
    ): AccessibilityInputConnection? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return withContext(Dispatchers.Main.immediate) {
            activeConnectionOnMain(service, expectedPackage, allowNullInputType)
        }
    }

    private fun activeConnectionOnMain(
        service: PhoneService,
        expectedPackage: String?,
        allowNullInputType: Boolean,
    ): AccessibilityInputConnection? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val im = service.inputMethod ?: return null
        if (!im.currentInputStarted) return null
        val info = im.currentInputEditorInfo ?: return null
        if (!allowNullInputType && info.inputType == InputType.TYPE_NULL) return null
        val editorPkg = info.packageName.orEmpty()
        // Reject stale connections bound to iCode's floating panel unless targeting iCode's own app (#59).
        if (editorPkg == service.packageName && expectedPackage != service.packageName) return null
        if (!expectedPackage.isNullOrBlank() && editorPkg != expectedPackage) return null
        return im.currentInputConnection
    }

    /** Polls for Android's async `startInput` and waits briefly past rapid focus-transition bounces (#58). */
    suspend fun waitForConnection(
        service: PhoneService,
        expectedPackage: String?,
        timeoutMillis: Long = WAIT_MILLIS,
        allowNullInputType: Boolean = false,
    ): AccessibilityInputConnection? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val deadline = SystemClock.uptimeMillis() + timeoutMillis
        while (true) {
            val conn = readActiveConnection(service, expectedPackage, allowNullInputType)
            if (conn != null) {
                val sinceStart = SystemClock.uptimeMillis() - service.imeLastStartUptime
                if (service.imeLastStartUptime > 0L && sinceStart in 0 until SETTLE_START_MILLIS) {
                    delay(SETTLE_START_MILLIS - sinceStart)
                    val settled = readActiveConnection(service, expectedPackage, allowNullInputType)
                    if (settled != null) return settled
                } else {
                    return conn
                }
            }
            if (SystemClock.uptimeMillis() >= deadline) return null
            delay(POLL_MILLIS)
        }
    }

    /** Clears existing text on the InputConnection channel (strictly ordered before `commitText`, #58). */
    suspend fun clearViaInputConnection(
        service: PhoneService,
        expectedPackage: String?,
        alreadySelected: Boolean,
        surroundingHint: Int,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        return withContext(Dispatchers.Main.immediate) {
            val conn = activeConnectionOnMain(service, expectedPackage, allowNullInputType = false) ?: return@withContext false
            if (!alreadySelected) conn.performContextMenuAction(android.R.id.selectAll)
            conn.commitText("", 1, null)
            if (surroundingHint > 0) conn.deleteSurroundingText(surroundingHint + 32, surroundingHint + 32)
            true
        }
    }

    /** Commits [text] on the main thread; turns newlines into Enter only for terminals ([sendNewlinesAsEnter]). */
    suspend fun commitLines(
        service: PhoneService,
        expectedPackage: String?,
        text: String,
        allowNullInputType: Boolean = false,
        sendNewlinesAsEnter: Boolean = false,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val sessionId = service.imeSessionId
        if (!sendNewlinesAsEnter) {
            val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
            return withContext(Dispatchers.Main.immediate) {
                if (service.imeSessionId != sessionId) return@withContext false
                val conn = activeConnectionOnMain(service, expectedPackage, allowNullInputType) ?: return@withContext false
                if (normalized.isNotEmpty()) conn.commitText(normalized, 1, null)
                true
            }
        }
        val lines = PhoneTerminal.splitLines(text)
        var committedAny = false
        for ((index, line) in lines.withIndex()) {
            val ok = withContext(Dispatchers.Main.immediate) {
                if (service.imeSessionId != sessionId) return@withContext false
                val conn = activeConnectionOnMain(service, expectedPackage, allowNullInputType) ?: return@withContext false
                if (line.isNotEmpty()) conn.commitText(line, 1, null)
                true
            }
            if (!ok) {
                if (committedAny) throw PhoneException("Terminal input interrupted mid-message; stopped to avoid duplicating text")
                return false
            }
            if (line.isNotEmpty()) committedAny = true
            if (index < lines.lastIndex) {
                delay(LINE_GAP_MILLIS)
                val enterOk = withContext(Dispatchers.Main.immediate) {
                    if (service.imeSessionId != sessionId) return@withContext false
                    val conn = activeConnectionOnMain(service, expectedPackage, allowNullInputType) ?: return@withContext false
                    sendKeyOnMain(conn, KeyEvent.KEYCODE_ENTER); true
                }
                if (!enterOk) throw PhoneException("Terminal input interrupted mid-message; stopped to avoid duplicating text")
                committedAny = true; delay(LINE_GAP_MILLIS)
            }
        }
        return true
    }

    /** Translates printable ASCII + newlines/tabs into virtual-keyboard `KeyEvent`s for key-only views. */
    suspend fun sendKeyChars(service: PhoneService, expectedPackage: String?, text: String, allowNullInputType: Boolean = true): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || text.isEmpty()) return false
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        if (!normalized.all { it == '\n' || it == '\t' || it.code in PRINTABLE }) return false
        val events = runCatching { KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(normalized.toCharArray()) }.getOrNull() ?: return false
        if (events.isEmpty()) return false
        val sessionId = service.imeSessionId
        return withContext(Dispatchers.Main.immediate) {
            if (service.imeSessionId != sessionId) return@withContext false
            val conn = activeConnectionOnMain(service, expectedPackage, allowNullInputType) ?: return@withContext false
            events.forEach { if (service.imeSessionId != sessionId) return@withContext false; conn.sendKeyEvent(it) }
            true
        }
    }

    /** Submits via editor action (when advertised) or Enter key event on a validated connection. */
    suspend fun submit(service: PhoneService, expectedPackage: String?, allowNullInputType: Boolean = true): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        return withContext(Dispatchers.Main.immediate) {
            val conn = activeConnectionOnMain(service, expectedPackage, allowNullInputType) ?: return@withContext false
            val action = service.inputMethod?.currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: 0
            if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
                conn.performEditorAction(action)
            } else {
                sendKeyOnMain(conn, KeyEvent.KEYCODE_ENTER)
            }
            true
        }
    }

    suspend fun sendKey(
        service: PhoneService,
        keyCode: Int,
        expectedPackage: String? = null,
        meta: Int = 0,
        allowNullInputType: Boolean = true,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        return withContext(Dispatchers.Main.immediate) {
            val conn = activeConnectionOnMain(service, expectedPackage, allowNullInputType) ?: return@withContext false
            sendKeyOnMain(conn, keyCode, meta)
            true
        }
    }

    private fun sendKeyOnMain(connection: AccessibilityInputConnection, keyCode: Int, meta: Int = 0) {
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
        var conn = waitForConnection(service, pkg, timeoutMillis = INITIAL_IME_WAIT_MILLIS, allowNullInputType = true)
        if ((conn == null || node?.isFocused != true) && (x > 0 || y > 0)) {
            gestures.tap(service, x, y)
            conn = waitForConnection(service, pkg, timeoutMillis = TAP_IME_WAIT_MILLIS, allowNullInputType = true)
            node?.refresh()
        }
        val beforeDesc = node?.contentDescription?.toString()
        val verifiable = node != null && !beforeDesc.isNullOrBlank() && !PhoneTerminal.looksLikeSecretPrompt(beforeDesc)

        var delivered = false
        if (conn != null) {
            val imeWrote = if (service.imeInputType == InputType.TYPE_NULL && isAsciiLines(text)) {
                sendKeyChars(service, pkg, text, allowNullInputType = true)
            } else {
                commitLines(service, pkg, text, allowNullInputType = true, sendNewlinesAsEnter = true)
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

    fun looksLikeTerminalNode(node: AccessibilityNodeInfo, pkg: String?, imeNullInputType: Boolean = false): Boolean {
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
    private const val POLL_MILLIS = 35L
    private const val WAIT_MILLIS = 320L
    private const val SETTLE_START_MILLIS = 45L
    private const val LINE_GAP_MILLIS = 30L
    private const val FOCUS_GAP_MILLIS = 120L
    private const val INITIAL_IME_WAIT_MILLIS = 200L
    private const val TAP_IME_WAIT_MILLIS = 650L
    private const val VERIFY_DESC_MILLIS = 300L
    private const val VERIFY_POLL_MILLIS = 40L
}
