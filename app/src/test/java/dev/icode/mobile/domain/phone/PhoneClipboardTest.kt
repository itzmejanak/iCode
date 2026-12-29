package dev.icode.mobile.domain.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for typed clipboard rules, background restrictions, redaction, and read-back checks (#86). */
class PhoneClipboardTest {
    @Test fun `background reads fail honestly with BACKGROUND_RESTRICTED`() {
        val blocked = PhoneClipboardRules.checkReadAllowed(iCodeForeground = false, serviceOn = false, ownPackage = "dev.icode.mobile.debug")
        assertEquals(PhoneErrorCode.BACKGROUND_RESTRICTED, blocked!!.code)
        assertTrue(blocked.format().contains("[BACKGROUND_RESTRICTED]"))
        assertTrue(blocked.format().contains("dev.icode.mobile.debug"))
        assertNull(PhoneClipboardRules.checkReadAllowed(iCodeForeground = true, serviceOn = false))
        assertNull("a window of phone control's takes the focus", PhoneClipboardRules.checkReadAllowed(iCodeForeground = false, serviceOn = true))
    }

    @Test fun `undo brings back only what was read just before iCode wrote over it`() {
        val undo = PhoneClipboardUndo<String>()
        undo.over("the user's")
        assertEquals("the user's", undo.clip)
        // Written over in another app, where iCode could not read what the user had copied since.
        undo.over(null)
        assertNull(undo.clip)
        undo.over("first")
        undo.restored("an older one")
        assertEquals("first", undo.clip)
        undo.restored(undo.clip!!)
        assertNull("once", undo.clip)
    }

    @Test fun `write validation accepts text MIME types and rejects unsupported types or missing payload`() {
        assertNull(PhoneClipboardRules.validateWrite(ClipboardRequest(ClipboardAction.Set, text = "hello", mimeType = "text/plain")))
        assertNull(PhoneClipboardRules.validateWrite(ClipboardRequest(ClipboardAction.Set, text = "<b>hi</b>", mimeType = "text/html")))
        val badMime = PhoneClipboardRules.validateWrite(ClipboardRequest(ClipboardAction.Set, text = "bytes", mimeType = "image/png"))
        assertEquals(PhoneErrorCode.UNSUPPORTED_TYPE, badMime!!.code)
        val missingText = PhoneClipboardRules.validateWrite(ClipboardRequest(ClipboardAction.Set, text = null))
        assertEquals(PhoneErrorCode.UNSUPPORTED_TYPE, missingText!!.code)
    }

    @Test fun `sensitive values never leak into redacted summaries, write results, or read-back errors`() {
        val secret = "s3cr3t-otp-998877"
        val summary = PhoneClipboardRules.redactedSummary(ClipboardAction.Set, "text/plain", secret.length, sensitive = true)
        assertFalse(summary.contains(secret))
        assertTrue(summary.contains("${secret.length} chars (redacted)"))
        assertTrue(summary.contains("sensitive"))

        val writeResult = ClipboardResult(
            action = ClipboardAction.Set,
            mimeType = "text/plain",
            charCount = secret.length,
            sensitive = true,
            verified = true,
            undoAvailable = true,
        ).format()
        assertFalse(writeResult.contains(secret))
        assertTrue(writeResult.contains("EXTRA_IS_SENSITIVE set (visual hint only)"))
        assertTrue(writeResult.contains("verified: true"))
        assertTrue(writeResult.contains("undo_available: true"))

        val mismatch = PhoneClipboardRules.verifyReadBack(secret, "other-secret-value")!!
        assertEquals(PhoneErrorCode.VERIFY_FAILED, mismatch.code)
        assertFalse(mismatch.message.contains(secret))
        assertFalse(mismatch.message.contains("other-secret-value"))
        assertNull(PhoneClipboardRules.verifyReadBack(secret, secret))
    }

    @Test fun `get result includes payload only on authorized read and formats empty clips cleanly`() {
        val read = ClipboardResult(ClipboardAction.Get, "text/plain", 5, sensitive = true, verified = true, text = "hello").format()
        assertTrue(read.contains("Clipboard (text/plain · 5 chars · sensitive)"))
        assertTrue(read.contains("hello"))
        val empty = ClipboardResult(ClipboardAction.Get, "text/plain", 0, verified = true, empty = true).format()
        assertEquals("Clipboard is empty.", empty)
    }

    @Test fun `action aliases parse predictably`() {
        assertEquals(ClipboardAction.Get, ClipboardAction.fromId("READ"))
        assertEquals(ClipboardAction.Set, ClipboardAction.fromId("copy"))
        assertEquals(ClipboardAction.Clear, ClipboardAction.fromId("clear"))
        assertEquals(ClipboardAction.Undo, ClipboardAction.fromId("restore"))
        assertNull(ClipboardAction.fromId("delete_all"))
    }

    @Test fun `oversized clipboard writes are rejected with UNSUPPORTED_TYPE`() {
        val huge = "a".repeat(PhoneClipboardRules.MAX_CLIP_CHARS + 1)
        val err = PhoneClipboardRules.validateWrite(ClipboardRequest(ClipboardAction.Set, text = huge))
        assertEquals(PhoneErrorCode.UNSUPPORTED_TYPE, err!!.code)
    }
}
