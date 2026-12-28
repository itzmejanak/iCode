package dev.icode.mobile.data.phone

import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.ControlTier
import dev.icode.mobile.domain.phone.VerificationClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneAuditLogTest {
    @Test
    fun `bounded ring buffer keeps newest entries first and notifies listeners`() {
        var latestCount = 0
        var clock = 100L
        val log = PhoneAuditLog(maxEntries = 3, clock = { clock++ }, onChange = { latestCount = it.size })

        log.record(ControlLayer.Internal, "phone_packages", "search chrome", ControlTier.Notify, VerificationClass.None, "ok")
        log.record(ControlLayer.Internal, "phone_launch", "com.android.chrome", ControlTier.Notify, VerificationClass.ForegroundMatch, "ok")
        log.record(ControlLayer.Ui, "phone_tap", "Tap [1]", ControlTier.Notify, VerificationClass.ScreenDelta, "ok")
        log.record(ControlLayer.Internal, "phone_clipboard", "text/plain · 12 chars (redacted)", ControlTier.Confirm, VerificationClass.ReadBack, "blocked", "BACKGROUND_RESTRICTED")

        assertEquals(3, latestCount)
        assertEquals(listOf("phone_clipboard", "phone_tap", "phone_launch"), log.entries().map { it.tool })
        assertEquals(103L, log.entries().first().timestampMs)

        log.clear()
        assertEquals(0, latestCount)
        assertTrue(log.entries().isEmpty())
    }

    @Test
    fun `entries strip control characters and bound lengths`() {
        val log = PhoneAuditLog()
        val entry = log.record(
            layer = ControlLayer.Internal,
            tool = "phone_clipboard",
            target = "line1\nline2\t" + "x".repeat(200),
            tier = ControlTier.Notify,
            verification = VerificationClass.ReadBack,
            outcome = "ok\r\n",
            detail = "meta\n" + "y".repeat(200),
        )
        assertFalse(entry.target.contains('\n'))
        assertFalse(entry.target.contains('\t'))
        assertEquals(80, entry.target.length)
        assertEquals("ok", entry.outcome)
        assertEquals(120, entry.detail.length)
    }
}
