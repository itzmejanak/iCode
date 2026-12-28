package dev.icode.mobile.domain.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for `phone_notifications` filtering, active-only honesty, and reply redaction. */
class PhoneNotificationsTest {
    private val items = listOf(
        ActiveNotificationEntry("k1", "com.chat.app", "Chat", 100L, "Alex", "Secret OTP 994411", actions = listOf(NotificationActionInfo(0, "Reply", supportsReply = true))),
        ActiveNotificationEntry("k2", "com.android.systemui", "System UI", 200L, "USB debugging", "Connected", ongoing = true, clearable = false),
        ActiveNotificationEntry("k3", "com.mail.app", "Mail", 300L, "Build passed", "CI green"),
    )

    @Test fun `filter sorts newest first and hides body search when includeText is false`() {
        val list = PhoneNotificationRules.filter(items, NotificationRequest(NotificationActionKind.List))
        assertEquals(listOf("k3", "k2", "k1"), list.map { it.key })

        val redactedSearch = PhoneNotificationRules.filter(items, NotificationRequest(NotificationActionKind.List, query = "OTP", includeText = false))
        assertTrue(redactedSearch.isEmpty())

        val fullSearch = PhoneNotificationRules.filter(items, NotificationRequest(NotificationActionKind.List, query = "OTP", includeText = true))
        assertEquals(listOf("k1"), fullSearch.map { it.key })
    }

    @Test fun `redacted summary and metadata format never leak notification bodies or replies`() {
        val secret = "my-private-reply-token"
        val summary = PhoneNotificationRules.redactedSummary(NotificationRequest(NotificationActionKind.Action, key = "k1", actionIndex = 0, replyText = secret))
        assertFalse(summary.contains(secret))
        assertTrue(summary.contains("redacted"))

        val formatted = NotificationResult(true, true, "Listed 1", items.take(1), includeText = false).format()
        assertTrue(formatted.contains("scope: active_only"))
        assertTrue(formatted.contains("content redacted"))
        assertFalse(formatted.contains("994411"))
    }
}
