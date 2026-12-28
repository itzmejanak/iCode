package dev.icode.mobile.domain.phone

import dev.icode.mobile.data.phone.PhoneSnapshotTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Structural snapshot versioning, cosmetic filtering, and activity parsing tests (#83). */
class PhoneSnapshotObserverTest {
    @Test
    fun `cosmetic events and overlays never bump snapshotVersion while structural changes do`() {
        val tracker = PhoneSnapshotTracker()
        val startSnap = tracker.snapshotVersion
        val startWin = tracker.windowVersion

        // Window change updates foreground identity and bumps both versions.
        assertEquals(
            SnapshotEventImpact.WindowStructural,
            tracker.onEvent(
                eventType = PhoneSnapshotEventRules.TYPE_WINDOW_STATE_CHANGED,
                contentChangeTypes = 0,
                packageName = "com.example.app",
                className = ".MainActivity",
                windowId = 7,
                windowTitle = "Example",
                ownPackage = "dev.icode.mobile",
                isOwnOverlay = false,
            ),
        )
        assertEquals(startSnap + 1, tracker.snapshotVersion)
        assertEquals(startWin + 1, tracker.windowVersion)
        assertEquals("com.example.app", tracker.foregroundPackage)
        assertEquals("com.example.app.MainActivity", tracker.foregroundActivity)
        assertEquals("Example", tracker.foregroundWindowTitle)

        // Own overlay, passive status-bar tick, caret blink, and text-only redraw keep versions steady.
        assertEquals(
            SnapshotEventImpact.Ignore,
            tracker.onEvent(PhoneSnapshotEventRules.TYPE_WINDOW_STATE_CHANGED, 0, "dev.icode.mobile", "FrameLayout", 99, null, "dev.icode.mobile", isOwnOverlay = true),
        )
        assertEquals(
            SnapshotEventImpact.Ignore,
            tracker.onEvent(PhoneSnapshotEventRules.TYPE_WINDOW_CONTENT_CHANGED, PhoneSnapshotEventRules.CONTENT_CHANGE_TYPE_SUBTREE, "com.android.systemui", null, 1, null, "dev.icode.mobile", false),
        )
        assertEquals(
            SnapshotEventImpact.Cosmetic,
            tracker.onEvent(PhoneSnapshotEventRules.TYPE_VIEW_TEXT_SELECTION_CHANGED, 0, "com.example.app", null, 7, null, "dev.icode.mobile", false),
        )
        assertEquals(
            SnapshotEventImpact.Cosmetic,
            tracker.onEvent(PhoneSnapshotEventRules.TYPE_WINDOW_CONTENT_CHANGED, PhoneSnapshotEventRules.CONTENT_CHANGE_TYPE_TEXT, "com.example.app", null, 7, null, "dev.icode.mobile", false),
        )
        assertEquals(startSnap + 1, tracker.snapshotVersion)
        assertEquals(startWin + 1, tracker.windowVersion)

        // Subtree layout change and scroll bump snapshotVersion only (not windowVersion).
        assertEquals(
            SnapshotEventImpact.ContentStructural,
            tracker.onEvent(PhoneSnapshotEventRules.TYPE_WINDOW_CONTENT_CHANGED, PhoneSnapshotEventRules.CONTENT_CHANGE_TYPE_SUBTREE, "com.example.app", null, 7, null, "dev.icode.mobile", false),
        )
        assertEquals(
            SnapshotEventImpact.ContentStructural,
            tracker.onEvent(PhoneSnapshotEventRules.TYPE_VIEW_SCROLLED, 0, "com.example.app", null, 7, null, "dev.icode.mobile", false),
        )
        assertEquals(startSnap + 3, tracker.snapshotVersion)
        assertEquals(startWin + 1, tracker.windowVersion)

        // Switching to another app with a generic view class clears stale prior activity.
        tracker.onEvent(PhoneSnapshotEventRules.TYPE_WINDOW_STATE_CHANGED, 0, "com.other.app", "android.widget.FrameLayout", 8, null, "dev.icode.mobile", false)
        assertEquals("com.other.app", tracker.foregroundPackage)
        assertNull(tracker.foregroundActivity)
        assertEquals(startWin + 2, tracker.windowVersion)
    }

    @Test
    fun `extractActivityClass and parseResumedActivity handle real Android formats`() {
        assertNull(PhoneSnapshotEventRules.extractActivityClass("android.widget.FrameLayout", "com.a.b"))
        assertEquals("com.a.b.HomeActivity", PhoneSnapshotEventRules.extractActivityClass(".HomeActivity", "com.a.b"))
        assertEquals("com.a.b.ui.Main", PhoneSnapshotEventRules.extractActivityClass("com.a.b.ui.Main", "com.a.b"))

        val mResumed = "    mResumedActivity: ActivityRecord{abc u0 com.android.chrome/org.chromium.chrome.browser.ChromeTabbedActivity t42}"
        assertEquals("com.android.chrome" to "org.chromium.chrome.browser.ChromeTabbedActivity", PhoneSnapshotEventRules.parseResumedActivity(mResumed))

        val topResumed = "  topResumedActivity=ActivityRecord{xyz u0 dev.icode.mobile.debug/.MainActivity t12}"
        assertEquals("dev.icode.mobile.debug" to "dev.icode.mobile.debug.MainActivity", PhoneSnapshotEventRules.parseResumedActivity(topResumed))
    }

    @Test
    fun `PhoneReading includes snapshot version in header when present and stays backward compatible at 0`() {
        val legacy = PhoneScreen(1, "com.whatsapp", "WhatsApp", emptyList(), keyboard = false, snapshotVersion = 0L)
        assertTrue(PhoneReading.text(legacy).startsWith("Screen 1 · WhatsApp (com.whatsapp)"))

        val versioned = PhoneScreen(2, "com.whatsapp", "WhatsApp", emptyList(), keyboard = false, snapshotVersion = 42L)
        assertTrue(PhoneReading.text(versioned).startsWith("Screen 2 · v42 · WhatsApp (com.whatsapp)"))
    }

    @Test
    fun `overlay, IME, unchanged TYPE_WINDOWS_CHANGED, and passive systemui never bump windowVersion`() {
        val tracker = PhoneSnapshotTracker()
        tracker.onEvent(PhoneSnapshotEventRules.TYPE_WINDOW_STATE_CHANGED, 0, "com.android.chrome", ".ChromeTabbedActivity", 5, "Chrome", "dev.icode.mobile.debug", isOwnOverlay = false)
        val win = tracker.windowVersion
        val snap = tracker.snapshotVersion

        // Cross-variant overlay (e.g. release dev.icode.mobile bubble) and IME window events are ignored.
        assertEquals(
            SnapshotEventImpact.Ignore,
            tracker.onEvent(PhoneSnapshotEventRules.TYPE_WINDOWS_CHANGED, 0, "", null, -1, null, "dev.icode.mobile.debug", isOwnOverlay = false, isOverlayOrImeEvent = false, appWindowSignatureChanged = false, activeSystemWindow = false),
        )
        assertEquals(
            SnapshotEventImpact.Ignore,
            tracker.onEvent(PhoneSnapshotEventRules.TYPE_WINDOW_STATE_CHANGED, 0, "dev.icode.mobile", "FrameLayout", 12, null, "dev.icode.mobile.debug", isOwnOverlay = false, isOverlayOrImeEvent = true, appWindowSignatureChanged = false, activeSystemWindow = false),
        )
        // Passive SystemUI status-bar window event (e.g. Infinix XOS network-speed tick) is ignored.
        assertEquals(
            SnapshotEventImpact.Ignore,
            tracker.onEvent(PhoneSnapshotEventRules.TYPE_WINDOW_STATE_CHANGED, 0, "com.android.systemui", "StatusBar", 1, null, "dev.icode.mobile.debug", isOwnOverlay = false, isOverlayOrImeEvent = false, appWindowSignatureChanged = false, activeSystemWindow = false),
        )
        assertEquals(win, tracker.windowVersion)
        assertEquals(snap, tracker.snapshotVersion)

        // Genuine active system window (Notification Shade / Volume Panel) still bumps windowVersion.
        assertEquals(
            SnapshotEventImpact.WindowStructural,
            tracker.onEvent(PhoneSnapshotEventRules.TYPE_WINDOW_STATE_CHANGED, 0, "com.android.systemui", "NotificationShade", 2, "Notification shade", "dev.icode.mobile.debug", isOwnOverlay = false, isOverlayOrImeEvent = false, appWindowSignatureChanged = true, activeSystemWindow = true),
        )
        assertEquals(win + 1, tracker.windowVersion)
    }

    @Test
    fun `state description and pane title changes bump snapshotVersion while text-only stays cosmetic`() {
        val tracker = PhoneSnapshotTracker()
        val snap0 = tracker.snapshotVersion
        assertEquals(
            SnapshotEventImpact.Cosmetic,
            tracker.onEvent(PhoneSnapshotEventRules.TYPE_WINDOW_CONTENT_CHANGED, PhoneSnapshotEventRules.CONTENT_CHANGE_TYPE_TEXT, "com.example.app", null, 3, null, "dev.icode.mobile", false),
        )
        assertEquals(
            SnapshotEventImpact.ContentStructural,
            tracker.onEvent(PhoneSnapshotEventRules.TYPE_WINDOW_CONTENT_CHANGED, PhoneSnapshotEventRules.CONTENT_CHANGE_TYPE_STATE_DESCRIPTION, "com.example.app", null, 3, null, "dev.icode.mobile", false),
        )
        assertEquals(
            SnapshotEventImpact.ContentStructural,
            tracker.onEvent(PhoneSnapshotEventRules.TYPE_WINDOW_CONTENT_CHANGED, PhoneSnapshotEventRules.CONTENT_CHANGE_TYPE_PANE_TITLE, "com.example.app", null, 3, null, "dev.icode.mobile", false),
        )
        assertEquals(snap0 + 2, tracker.snapshotVersion)

        assertEquals(16, dev.icode.mobile.data.phone.PhoneSnapshotObserver.shiftTolerancePx(PhoneBounds(0, 0, 20, 20)))
        assertEquals(30, dev.icode.mobile.data.phone.PhoneSnapshotObserver.shiftTolerancePx(PhoneBounds(0, 0, 60, 80)))
        assertEquals(48, dev.icode.mobile.data.phone.PhoneSnapshotObserver.shiftTolerancePx(PhoneBounds(0, 0, 400, 200)))
    }
}
