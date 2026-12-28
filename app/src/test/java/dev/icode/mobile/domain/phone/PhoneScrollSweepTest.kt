package dev.icode.mobile.domain.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for deduplicated intermediate read-only capture during multi-swipe/long scrolls. */
class PhoneScrollSweepTest {
    private fun el(num: Int, role: String, label: String, states: List<String> = emptyList()) =
        PhoneElement(num, role, label, states, emptySet(), PhoneBounds(0, 0, 100, 40), "com.android.chrome", listOf(0, num))

    @Test
    fun `captures unique scrolled-past items once and excludes items still visible on final screen`() {
        val s1 = PhoneScreen(1, "com.android.chrome", "Form", listOf(el(1, "web page", ""), el(2, "heading", "Q1 Name"), el(3, "field", "Q1", listOf("Alice"))), keyboard = false, web = true)
        val s2 = PhoneScreen(2, "com.android.chrome", "Form", listOf(el(1, "field", "Q1", listOf("Alice")), el(2, "heading", "Q2 Role"), el(3, "radio", "Engineer", listOf("checked"))), keyboard = false, web = true)
        val s3 = PhoneScreen(3, "com.android.chrome", "Form", listOf(el(1, "heading", "Q3 Submit"), el(2, "button", "Submit")), keyboard = false, web = true)

        val out = PhoneScrollSweep.build(listOf(s1, s2), s3, requestedSwipes = 3, completedSwipes = 2, reachedEnd = true, direction = PhoneDirection.Down)
        assertTrue(out.contains("Scrolled down 2/3 times (reached end of scrollable area)"))
        assertTrue(out.contains("Scrolled past (read-only context — do NOT act on these items"))
        assertTrue(out.contains("heading \"Q1 Name\""))
        assertTrue(out.contains("field \"Q1\" · Alice"))
        assertTrue(out.contains("heading \"Q2 Role\""))
        assertTrue(out.contains("radio \"Engineer\" · checked"))
        // Deduplicated: Q1 field appeared on both s1 and s2, emitted exactly once.
        assertEquals(1, Regex("""field "Q1"""").findAll(out).count())
        // Final-screen items are not duplicated inside the scrolled-past section.
        assertFalse(out.contains("button \"Submit\""))
        assertFalse(out.contains("web page"))
    }
}
