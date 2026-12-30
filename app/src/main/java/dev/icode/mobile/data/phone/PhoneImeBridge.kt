package dev.icode.mobile.data.phone

import android.accessibilityservice.InputMethod.AccessibilityInputConnection
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import androidx.annotation.RequiresApi
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhoneTerminal
import dev.icode.mobile.domain.phone.PhoneTyping
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * iCode's keyboard connection, Android 13+ (`AccessibilityService.InputMethod`, #58). It writes only where
 * the connection is proven to be the field's own ([awaitOwn], #92), checks the app it is in, rejects dummy
 * `TYPE_NULL` sessions for normal fields, and keeps what it sends in order on the service's main thread.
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

    /**
     * Waits until the keyboard's connection is [node]'s own ([PhoneTyping.connected]) and gives its session;
     * null when it never is. [since] is the session before the field was given the focus; null when it had it.
     */
    suspend fun awaitOwn(service: PhoneService, node: AccessibilityNodeInfo, expectedPackage: String?, since: Long?, timeoutMillis: Long): Long? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val began = SystemClock.uptimeMillis()
        val first = service.imeSessionId
        while (true) {
            val waited = SystemClock.uptimeMillis() - began
            val session = service.imeSessionId
            val focused = node.refresh() && node.isFocused
            val connection = if (focused) readActiveConnection(service, expectedPackage) else null
            if (connection != null) {
                // A field that had the focus already is connected once nothing changes any more.
                val fresh = if (since != null) session > since else session == first && waited >= QUIET_MILLIS
                val field = node.text?.toString()?.takeUnless { node.isPassword }
                if (PhoneTyping.connected(focused = true, fresh, field, text(connection)?.text) && service.imeSessionId == session) return session
            }
            if (waited >= timeoutMillis) return null
            delay(OWN_POLL_MILLIS)
        }
    }

    /** Puts [text] [into] what the field of [session] holds. False when the connection is another one by now. */
    suspend fun write(service: PhoneService, session: Long, expectedPackage: String?, text: String, into: PhoneTyping.Into): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val connection = readActiveConnection(service, expectedPackage) ?: return false
        val range = text(connection)?.let { PhoneTyping.range(into, it.end, it.selected) }
        return withContext(Dispatchers.Main.immediate) {
            if (service.imeSessionId != session || activeConnectionOnMain(service, expectedPackage, allowNullInputType = false) == null) return@withContext false
            if (range != null) connection.setSelection(range.first, range.last)
            else if (into == PhoneTyping.Into.All) connection.performContextMenuAction(android.R.id.selectAll)
            connection.commitText(text.replace("\r\n", "\n").replace('\r', '\n'), 1, null)
            true
        }
    }

    /** What the connected field holds, for one whose view does not show it. */
    suspend fun held(service: PhoneService, expectedPackage: String?): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return readActiveConnection(service, expectedPackage)?.let { text(it)?.text }
    }

    /** What a connected field holds: its [text], where that ends, and what is selected. */
    private class Held(val text: String, val end: Int, val selected: IntRange?)

    /** It asks the app, so never on the main thread. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun text(connection: AccessibilityInputConnection): Held? = withContext(Dispatchers.IO) {
        runCatching { connection.getSurroundingText(MAX_HELD, MAX_HELD, 0) }.getOrNull()?.let { around ->
            val from = around.offset.coerceAtLeast(0)
            val (start, end) = minOf(around.selectionStart, around.selectionEnd) to maxOf(around.selectionStart, around.selectionEnd)
            Held(around.text.toString(), from + around.text.length, if (start < 0) null else from + start..from + end)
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

    private val PRINTABLE = 0x20..0x7e
    private const val POLL_MILLIS = 35L
    private const val WAIT_MILLIS = 320L
    private const val SETTLE_START_MILLIS = 45L
    private const val LINE_GAP_MILLIS = 30L
    private const val OWN_POLL_MILLIS = 8L
    private const val QUIET_MILLIS = 60L
    private const val MAX_HELD = 100_000
}
