package dev.icode.mobile.data.phone

import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which of the phone's reports iCode looks at. */
class PhoneReportsTest {
    private val reports = PhoneReports()
    private var read = 0

    @Test
    fun `a press is read only during an act, and only in the window of its control`() {
        assertTrue("the user's own, before", press(window = WINDOW))
        assertEquals(0, read)
        val watch = reports.watch(AccessibilityNodeInfo())
        assertTrue(press(watch.window))
        assertEquals(1, read)
        assertEquals(1, watch.heard.value)
        assertTrue("another app's", press(watch.window + 1))
        reports.drop()
        assertTrue("the user's own, after", press(watch.window))
        assertEquals(1, read)
        assertEquals(1, watch.heard.value)
    }

    @Test
    fun `what is no press is left to the screen's own bookkeeping`() {
        reports.watch(AccessibilityNodeInfo())
        listOf(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, AccessibilityEvent.TYPE_VIEW_SCROLLED).forEach { assertFalse(heard(it, WINDOW)) }
        assertEquals(0, read)
    }

    @Test
    fun `Android is asked for presses at once and without delay, and never for texts`() {
        listOf("xml", "xml-v33").forEach { folder ->
            val config = File("src/main/res/$folder/phone_service.xml").readText()
            val types = config.substringAfter("accessibilityEventTypes=\"").substringBefore('"').split('|')
            assertTrue(folder, "typeViewClicked" in types && "typeViewLongClicked" in types)
            assertTrue(folder, types.none { "Text" in it || "Focused" in it || "AllMask" in it })
            assertTrue(folder, "android:notificationTimeout=\"0\"" in config)
        }
    }

    private fun press(window: Int) = heard(AccessibilityEvent.TYPE_VIEW_CLICKED, window)

    private fun heard(type: Int, window: Int) = reports.heard(type, window) { read++; PhoneReports.Press(1L) { null } }

    private companion object {
        const val WINDOW = 7
    }
}
