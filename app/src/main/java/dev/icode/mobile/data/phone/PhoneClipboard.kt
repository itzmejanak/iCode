package dev.icode.mobile.data.phone

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import dev.icode.mobile.domain.phone.ClipboardAction
import dev.icode.mobile.domain.phone.ClipboardRequest
import dev.icode.mobile.domain.phone.ClipboardResult
import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.PhoneClipboardRules
import dev.icode.mobile.domain.phone.PhoneControlException
import dev.icode.mobile.domain.phone.PhoneErrorCode
import dev.icode.mobile.domain.phone.PhoneStepOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Typed Android clipboard owner (#86) supporting get, set, clear, and in-memory undo.
 * Never logs, audits, or persists raw clipboard text; marks sensitive writes with
 * `EXTRA_IS_SENSITIVE` (visual privacy hint only — actual access control is `AssistantGate`).
 */
internal class PhoneClipboard(
    context: Context,
    private val ownPackage: String = context.packageName,
    private val isForeground: () -> Boolean,
) {
    private val app = context.applicationContext
    private val lock = Any()
    private var previousClip: ClipData? = null

    suspend fun execute(request: ClipboardRequest): ClipboardResult = withContext(Dispatchers.Main.immediate) {
        val manager = app.getSystemService(ClipboardManager::class.java)
            ?: fail(PhoneErrorCode.UNAVAILABLE, "Android ClipboardManager is unavailable")
        when (request.action) {
            ClipboardAction.Get -> read(manager)
            ClipboardAction.Set -> write(manager, request)
            ClipboardAction.Clear -> clear(manager)
            ClipboardAction.Undo -> undo(manager)
        }
    }

    private fun read(manager: ClipboardManager): ClipboardResult {
        PhoneClipboardRules.checkReadAllowed(isForeground(), ownPackage)?.let { throw PhoneControlException(it) }
        if (!manager.hasPrimaryClip()) {
            return ClipboardResult(ClipboardAction.Get, ClipboardRequest.DEFAULT_MIME, 0, verified = true, empty = true)
        }
        val clip = manager.primaryClip
            ?: fail(PhoneErrorCode.BACKGROUND_RESTRICTED, "Android withheld the clipboard contents ($ownPackage is not foreground-focused)")
        if (clip.itemCount == 0) {
            return ClipboardResult(ClipboardAction.Get, ClipboardRequest.DEFAULT_MIME, 0, verified = true, empty = true)
        }
        val mime = clip.description?.takeIf { it.mimeTypeCount > 0 }?.getMimeType(0) ?: ClipboardRequest.DEFAULT_MIME
        val joined = (0 until clip.itemCount).mapNotNull { i ->
            val it = clip.getItemAt(i)
            (if (mime == MIME_HTML) it.htmlText else null) ?: it.coerceToText(app)?.toString()
        }.joinToString("\n")
        val truncated = joined.length > PhoneClipboardRules.MAX_CLIP_CHARS
        val text = if (truncated) joined.take(PhoneClipboardRules.MAX_CLIP_CHARS) else joined
        val sensitive = isMarkedSensitive(clip.description)
        return ClipboardResult(
            action = ClipboardAction.Get,
            mimeType = mime,
            charCount = text.length,
            sensitive = sensitive,
            verified = true,
            text = text,
            undoAvailable = synchronized(lock) { previousClip != null },
            note = if (truncated) "Clipboard exceeded ${PhoneClipboardRules.MAX_CLIP_CHARS} chars and was truncated." else null,
        )
    }

    private fun write(manager: ClipboardManager, request: ClipboardRequest): ClipboardResult {
        PhoneClipboardRules.validateWrite(request)?.let { throw PhoneControlException(it) }
        val text = request.text!!
        val mime = request.mimeType.trim().lowercase()
        val foreground = isForeground()
        if (foreground) capturePrevious(manager)

        val clip = if (mime == MIME_HTML) {
            ClipData.newHtmlText(request.label, text, text)
        } else {
            ClipData.newPlainText(request.label, text)
        }
        if (request.sensitive) applySensitiveHint(clip.description)
        manager.setPrimaryClip(clip)

        val verified = if (foreground) {
            val readItem = manager.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
            val readBack = (if (mime == MIME_HTML) readItem?.htmlText else null) ?: readItem?.coerceToText(app)?.toString()
            PhoneClipboardRules.verifyReadBack(text, readBack)?.let { throw PhoneControlException(it) }
            true
        } else {
            false
        }
        val note = if (!foreground) "Written while iCode is in background; read-back verification skipped (Android 10+)" else null
        return ClipboardResult(
            action = ClipboardAction.Set,
            mimeType = mime,
            charCount = text.length,
            sensitive = request.sensitive,
            verified = verified,
            undoAvailable = synchronized(lock) { previousClip != null },
            note = note,
        )
    }

    private fun clear(manager: ClipboardManager): ClipboardResult {
        val foreground = isForeground()
        if (foreground) capturePrevious(manager)
        manager.clearPrimaryClip()
        val verified = if (foreground) {
            if (manager.hasPrimaryClip()) {
                fail(PhoneErrorCode.VERIFY_FAILED, "Clipboard still reports content after clearPrimaryClip()")
            }
            true
        } else {
            false
        }
        val note = if (!foreground) "Cleared while iCode is in background; read-back verification skipped" else null
        return ClipboardResult(
            action = ClipboardAction.Clear,
            mimeType = ClipboardRequest.DEFAULT_MIME,
            charCount = 0,
            verified = verified,
            undoAvailable = synchronized(lock) { previousClip != null },
            empty = true,
            note = note,
        )
    }

    private fun undo(manager: ClipboardManager): ClipboardResult {
        val saved = synchronized(lock) { previousClip }
            ?: fail(PhoneErrorCode.NOT_FOUND, "No previous clipboard content retained for undo")
        val foreground = isForeground()
        manager.setPrimaryClip(saved)
        val mime = saved.description?.takeIf { it.mimeTypeCount > 0 }?.getMimeType(0) ?: ClipboardRequest.DEFAULT_MIME
        val savedItem = saved.takeIf { it.itemCount > 0 }?.getItemAt(0)
        val expected = (if (mime == MIME_HTML) savedItem?.htmlText else null) ?: savedItem?.coerceToText(app)?.toString().orEmpty()
        val verified = if (foreground) {
            val readItem = manager.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
            val readBack = (if (mime == MIME_HTML) readItem?.htmlText else null) ?: readItem?.coerceToText(app)?.toString()
            PhoneClipboardRules.verifyReadBack(expected, readBack)?.let { throw PhoneControlException(it) }
            true
        } else {
            false
        }
        synchronized(lock) { if (previousClip === saved) previousClip = null }
        val note = if (!foreground) "Restored while iCode is in background; read-back verification skipped" else null
        return ClipboardResult(
            action = ClipboardAction.Undo,
            mimeType = mime,
            charCount = expected.length,
            sensitive = isMarkedSensitive(saved.description),
            verified = verified,
            undoAvailable = false,
            note = note,
        )
    }

    private fun capturePrevious(manager: ClipboardManager) {
        if (!manager.hasPrimaryClip()) return
        val existing = runCatching { manager.primaryClip }.getOrNull() ?: return
        synchronized(lock) { previousClip = existing }
    }

    private fun applySensitiveHint(description: ClipDescription?) {
        if (description == null) return
        val key = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ClipDescription.EXTRA_IS_SENSITIVE
        } else {
            LEGACY_EXTRA_IS_SENSITIVE
        }
        description.extras = (description.extras ?: PersistableBundle()).apply { putBoolean(key, true) }
    }

    private fun isMarkedSensitive(description: ClipDescription?): Boolean {
        val extras = description?.extras ?: return false
        val key = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ClipDescription.EXTRA_IS_SENSITIVE
        } else {
            LEGACY_EXTRA_IS_SENSITIVE
        }
        return extras.getBoolean(key, false)
    }

    private fun fail(code: PhoneErrorCode, message: String): Nothing =
        throw PhoneControlException(PhoneStepOutcome.Error(code, message, ControlLayer.Internal))

    private companion object {
        const val MIME_HTML = "text/html"
        const val LEGACY_EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }
}
