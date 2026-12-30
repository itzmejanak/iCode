package dev.icode.mobile.domain.phone

import dev.icode.mobile.domain.phone.PhoneTyping.Into
import dev.icode.mobile.domain.phone.PhoneTyping.Outcome
import dev.icode.mobile.domain.phone.PhoneTyping.Way
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneTypingTest {
    @Test
    fun `each kind of field has one way`() {
        assertEquals("Android's own, one line or several", Way.Direct, way(inWeb = false, input = false))
        assertEquals("a page's input", Way.Direct, way(inWeb = true, input = true))
        assertEquals("a page's box or rich editor", Way.Keyboard, way(inWeb = true, input = false))
        assertEquals("one that takes no text directly", Way.Keyboard, way(takesText = false, inWeb = false, input = true))
        assertEquals("before Android 13", Way.Paste, way(inWeb = true, input = false, keyboard = false))
    }

    @Test
    fun `the last field's connection is not this field's`() {
        assertFalse("no focus", PhoneTyping.connected(focused = false, fresh = true, field = "", connection = ""))
        assertFalse("not made since", PhoneTyping.connected(focused = true, fresh = false, field = "", connection = ""))
        assertFalse("holds the last field's text", PhoneTyping.connected(focused = true, fresh = false, field = "", connection = "Claude Code"))
        assertFalse("made since, for another field", PhoneTyping.connected(focused = true, fresh = true, field = "Asha", connection = "Claude Code"))
    }

    @Test
    fun `it is when it was made since, or holds the same text`() {
        assertTrue(PhoneTyping.connected(focused = true, fresh = true, field = "", connection = ""))
        assertTrue(PhoneTyping.connected(focused = true, fresh = true, field = "Bug: ", connection = null))
        assertTrue("a password cannot be compared", PhoneTyping.connected(focused = true, fresh = true, field = null, connection = "••••"))
        assertTrue(PhoneTyping.connected(focused = true, fresh = false, field = "First note\nand more", connection = "First note and more"))
        assertTrue("a prompt the page draws in it", PhoneTyping.connected(focused = true, fresh = true, field = "Write here", connection = ""))
    }

    @Test
    fun `a text replaced has arrived when the field holds it and nothing else`() {
        assertEquals(Outcome.Arrived, PhoneTyping.outcome("hello world", "", "hello world", Into.All))
        assertEquals(Outcome.Arrived, PhoneTyping.outcome("line1\nline2\n", "old", "line1\r\nline2", Into.All))
        assertEquals(Outcome.Arrived, PhoneTyping.outcome("hello", "hello", "hello", Into.All))
        assertEquals(Outcome.Arrived, PhoneTyping.outcome("", "hello", "", Into.All))
        assertEquals("the old text holds the new one", Outcome.Nothing, PhoneTyping.outcome("hello world", "hello world", "hello", Into.All))
        assertEquals(Outcome.Nothing, PhoneTyping.outcome("", "", "hello", Into.All))
        assertEquals("written twice", Outcome.Changed, PhoneTyping.outcome("hellohello", "", "hello", Into.All))
        assertEquals("the field's own form of it", Outcome.Changed, PhoneTyping.outcome("(555) 01", "", "55501", Into.All))
    }

    @Test
    fun `a text added has arrived when it comes after what was there`() {
        assertEquals(Outcome.Arrived, PhoneTyping.outcome("abcXYZ", "abc", "XYZ", Into.End))
        assertEquals(Outcome.Arrived, PhoneTyping.outcome("abcabc", "abc", "abc", Into.End))
        assertEquals(Outcome.Arrived, PhoneTyping.outcome("123-456", "123", "456", Into.End))
        assertEquals(Outcome.Arrived, PhoneTyping.outcome("hello world.", "hello", "world", Into.End))
        assertEquals(Outcome.Nothing, PhoneTyping.outcome("abc", "abc", "XYZ", Into.End))
        assertEquals(Outcome.Changed, PhoneTyping.outcome("abc WRONG XYZ", "abc", "XYZ", Into.End))
        assertEquals("before it", Outcome.Changed, PhoneTyping.outcome("fixedBug: ", "Bug: ", "fixed", Into.End))
    }

    @Test
    fun `a text goes over what was selected, as when a person types (#94)`() {
        val old = "1) Refactored API tests 2) Wrote docs"
        val all = PhoneTyping.into(replace = false, start = 0, end = old.length)
        assertEquals("1) Tests", PhoneTyping.expected(old, "1) Tests", all))
        assertEquals("twice in it", Outcome.Changed, PhoneTyping.outcome("${old}1) Tests", old, "1) Tests", all))
        assertEquals(Outcome.Arrived, PhoneTyping.outcome("1) Tests", old, "1) Tests", all))
        assertEquals(Outcome.Nothing, PhoneTyping.outcome(old, old, "1) Tests", all))
        val word = PhoneTyping.into(replace = false, start = 9, end = 4)
        assertEquals("either way round", Into.Selection(4, 9), word)
        assertEquals("the slow fox", PhoneTyping.expected("the quick fox", "slow", word))
        assertEquals(Outcome.Arrived, PhoneTyping.outcome("the slow fox", "the quick fox", "slow", word))
        assertEquals("what stays after it is gone", Outcome.Changed, PhoneTyping.outcome("the slow", "the quick fox", "slow", word))
        assertEquals("a selection past what a browser shows", "new", PhoneTyping.expected(old, "new", PhoneTyping.into(false, 0, 99_999)))
    }

    @Test
    fun `without a selection it comes after what is there, and replace takes everything`() {
        assertEquals(Into.End, PhoneTyping.into(replace = false, start = -1, end = -1))
        assertEquals("a cursor selects nothing", Into.End, PhoneTyping.into(replace = false, start = 3, end = 3))
        assertEquals(Into.All, PhoneTyping.into(replace = true, start = 1, end = 2))
    }

    @Test
    fun `the keyboard selects what the text takes the place of`() {
        assertEquals(0..10, PhoneTyping.range(Into.All, length = 10, live = null))
        assertEquals(10..10, PhoneTyping.range(Into.End, length = 10, live = 2..5))
        assertEquals("as the field itself counts", 3..6, PhoneTyping.range(Into.Selection(2, 5), length = 10, live = 3..6))
        assertEquals("not selected there any more", 2..5, PhoneTyping.range(Into.Selection(2, 5), length = 10, live = 7..7))
        assertEquals(2..10, PhoneTyping.range(Into.Selection(2, 50), length = 10, live = null))
    }

    @Test
    fun `a field that tidies its value keeps it, an emptied or a mixed one does not`() {
        assertTrue(PhoneTyping.kept("1000", "1,000.00"))
        assertTrue(PhoneTyping.kept("sw1a 1aa", "SW1A 1AA"))
        assertTrue(PhoneTyping.kept("a line\n", "a line"))
        assertFalse(PhoneTyping.kept("Lake Road", ""))
        assertFalse(PhoneTyping.kept("It works", "It worksI have to check everything"))
        assertFalse(PhoneTyping.kept("", "Asha"))
    }

    @Test
    fun `a long text of which a browser shows the beginning alone is kept, and another one is not`() {
        val long = "नमस्ते\n".repeat(2_000)
        val shown = String(long.toByteArray().copyOf(9_999), Charsets.UTF_8).trimEnd('\uFFFD')
        assertTrue(PhoneTyping.cut(shown))
        assertTrue(PhoneTyping.kept(long, shown))
        assertFalse(PhoneTyping.kept("Other$long", shown))
        assertFalse("not as long as the browser shows", PhoneTyping.cut("a".repeat(9_000)) || PhoneTyping.cut("a".repeat(12_000)))
        assertFalse(PhoneTyping.kept(long, long.take(500)))
    }

    @Test
    fun `at the top a finger that scrolls up would reload the page`() {
        assertTrue("a page that fits the screen", PhoneSwipes.pullsPageDown(web = true, canGoUp = emptyList()))
        assertTrue(PhoneSwipes.pullsPageDown(web = true, canGoUp = listOf(false, false)))
        assertFalse(PhoneSwipes.pullsPageDown(web = true, canGoUp = listOf(false, true)))
        assertFalse("a game or a map", PhoneSwipes.pullsPageDown(web = false, canGoUp = emptyList()))
    }

    @Test
    fun `two taps close together are kept apart, so that they are not a double tap`() {
        val pro = PhonePoint(539f, 611f)
        assertEquals(PhoneSwipes.APART_MILLIS - 100, PhoneSwipes.pauseBeforeTap(pro, 49, 755, sinceMillis = 100, slop = 600))
        assertEquals(0L, PhoneSwipes.pauseBeforeTap(pro, 539, 1900, sinceMillis = 100, slop = 300))
        assertEquals(0L, PhoneSwipes.pauseBeforeTap(pro, 539, 611, sinceMillis = 400, slop = 300))
        assertEquals(0L, PhoneSwipes.pauseBeforeTap(null, 539, 611, sinceMillis = 0, slop = 300))
    }

    private fun way(takesText: Boolean = true, inWeb: Boolean, input: Boolean, keyboard: Boolean = true) = PhoneTyping.way(takesText, inWeb, input, keyboard)
}
