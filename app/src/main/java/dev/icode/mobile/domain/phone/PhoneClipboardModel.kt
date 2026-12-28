package dev.icode.mobile.domain.phone

/** Supported typed clipboard operations (#86). */
enum class ClipboardAction(val id: String) {
    Get("get"),
    Set("set"),
    Clear("clear"),
    Undo("undo"),
    ;

    companion object {
        fun fromId(raw: String): ClipboardAction? = when (raw.trim().lowercase()) {
            "get", "read" -> Get
            "set", "write", "copy" -> Set
            "clear", "empty" -> Clear
            "undo", "restore" -> Undo
            else -> null
        }
    }
}

/** Structured clipboard request shared by `PhoneClipboard` and `phone_clipboard`. */
data class ClipboardRequest(
    val action: ClipboardAction,
    val text: String? = null,
    val mimeType: String = DEFAULT_MIME,
    val label: String = DEFAULT_LABEL,
    val sensitive: Boolean = false,
) {
    companion object {
        const val DEFAULT_MIME = "text/plain"
        const val DEFAULT_LABEL = "iCode"
    }
}

/**
 * Typed clipboard outcome (#86).
 * Raw clipboard content is NEVER placed into summaries, narration, logs, or audit entries;
 * [text] is populated only for an authorized [ClipboardAction.Get] tool response.
 */
data class ClipboardResult(
    val action: ClipboardAction,
    val mimeType: String,
    val charCount: Int,
    val sensitive: Boolean = false,
    val verified: Boolean = false,
    val text: String? = null,
    val undoAvailable: Boolean = false,
    val empty: Boolean = false,
    val note: String? = null,
) {
    fun format(): String = buildString {
        if (action == ClipboardAction.Get) {
            if (empty) {
                append("Clipboard is empty.")
            } else {
                append("Clipboard (").append(mimeType).append(" · ").append(charCount).append(" chars")
                if (sensitive) append(" · sensitive")
                appendLine(')')
                append(text.orEmpty())
            }
        } else {
            append("Clipboard ").append(action.id).append(": ")
            append(if (empty) "empty" else PhoneControlRouter.redactMetadata(mimeType, charCount))
            if (sensitive) append(" · EXTRA_IS_SENSITIVE set (visual hint only)")
            append("\nverified: ").append(verified)
            append("\nundo_available: ").append(undoAvailable)
        }
        if (!note.isNullOrBlank()) append("\nnote: ").append(note)
    }
}

/** Pure JVM validation, redaction, and Android 10+ restriction rules for clipboard operations (#86). */
object PhoneClipboardRules {
    const val MAX_CLIP_CHARS = 100_000
    val SUPPORTED_WRITE_MIMES = setOf("text/plain", "text/html")

    /** Returns `BACKGROUND_RESTRICTED` honestly whenever Android 10+ blocks reads from background. */
    fun checkReadAllowed(iCodeForeground: Boolean, ownPackage: String = ""): PhoneStepOutcome.Error? =
        if (iCodeForeground) null
        else PhoneStepOutcome.Error(
            code = PhoneErrorCode.BACKGROUND_RESTRICTED,
            message = "Android 10+ blocks clipboard reads while ${ownPackage.ifBlank { "iCode" }} is in the background",
            layer = ControlLayer.Internal,
            recovery = "Bring ${ownPackage.ifBlank { "iCode" }} to the foreground or hand over to the user to paste",
        )

    /** Validates MIME type and non-null payload before touching the system clipboard. */
    fun validateWrite(request: ClipboardRequest): PhoneStepOutcome.Error? {
        val mime = request.mimeType.trim().lowercase()
        if (mime !in SUPPORTED_WRITE_MIMES) {
            return PhoneStepOutcome.Error(
                code = PhoneErrorCode.UNSUPPORTED_TYPE,
                message = "Unsupported clipboard MIME type “$mime”",
                layer = ControlLayer.Internal,
                recovery = "Supported types: ${SUPPORTED_WRITE_MIMES.sorted().joinToString(", ")}",
            )
        }
        if (request.action == ClipboardAction.Set && request.text == null) {
            return PhoneStepOutcome.Error(
                code = PhoneErrorCode.UNSUPPORTED_TYPE,
                message = "Missing text payload for clipboard set",
                layer = ControlLayer.Internal,
            )
        }
        if (request.action == ClipboardAction.Set && (request.text?.length ?: 0) > MAX_CLIP_CHARS) {
            return PhoneStepOutcome.Error(
                code = PhoneErrorCode.UNSUPPORTED_TYPE,
                message = "Clipboard text exceeds limit (${request.text!!.length} > $MAX_CLIP_CHARS chars)",
                layer = ControlLayer.Internal,
                recovery = "Shorten the clipboard payload below $MAX_CLIP_CHARS chars",
            )
        }
        return null
    }

    /** Strictly redacted summary safe for live narration, approvals, logs, and [PhoneAuditEntry]. */
    fun redactedSummary(
        action: ClipboardAction,
        mimeType: String = ClipboardRequest.DEFAULT_MIME,
        charCount: Int = 0,
        sensitive: Boolean = false,
    ): String = when (action) {
        ClipboardAction.Get -> "Read clipboard"
        ClipboardAction.Clear -> "Clear clipboard"
        ClipboardAction.Undo -> "Restore previous clipboard"
        ClipboardAction.Set -> buildString {
            append("Write clipboard (").append(PhoneControlRouter.redactMetadata(mimeType, charCount))
            if (sensitive) append(" · sensitive")
            append(')')
        }
    }

    /** Verifies read-back payload matches expected text without ever putting raw text in the error message. */
    fun verifyReadBack(expected: String, actual: String?): PhoneStepOutcome.Error? =
        if (actual == expected) null
        else PhoneStepOutcome.Error(
            code = PhoneErrorCode.VERIFY_FAILED,
            message = "Clipboard read-back mismatch (expected ${expected.length} chars, got ${actual?.length ?: -1} chars)",
            layer = ControlLayer.Internal,
            recovery = "Retry while iCode is in the foreground",
        )
}
