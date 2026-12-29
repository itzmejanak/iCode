package dev.icode.mobile.domain.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A control keeps its number for as long as it exists, and no other ever gets it. */
class PhoneNumbersTest {
    private val numbers = PhoneNumbers<String>()

    @Test
    fun `a new screen is numbered in reading order, and the same again on every look`() {
        assertEquals(listOf(1, 2, 3), look(row("a", "Anna"), row("b", "Ben"), row("c", "Carl")))
        assertEquals(listOf(1, 2, 3), look(row("a", "Anna"), row("b", "Ben"), row("c", "Carl")))
    }

    @Test
    fun `what is inserted above gets a new number, and the rest keep theirs`() {
        look(row("a", "Anna"), row("b", "Ben"))
        assertEquals(listOf(3, 1, 2), look(row("x", "New"), row("a", "Anna"), row("b", "Ben")))
        assertEquals("moved, and with another count", listOf(2, 1), look(row("b", "Ben · 2 new"), row("a", "Anna")))
    }

    @Test
    fun `scrolled away and back it is known again`() {
        look(row("a", "Anna"), row("b", "Ben"), row("c", "Carl"))
        assertEquals(listOf(3, 4), look(row("c", "Carl"), row("d", "Dora")))
        assertEquals(listOf(1, 2, 3), look(row("a", "Anna"), row("b", "Ben"), row("c", "Carl")))
    }

    @Test
    fun `a row handed to another entry is a new control`() {
        look(row("a", "Anna"), row("b", "Ben"))
        assertEquals(listOf(2, 3), look(row("b", "Ben"), row("a", "Carl")))
        assertEquals("Anna in another row's view, which was Ben's", listOf(4), look(row("b", "Anna")))
    }

    @Test
    fun `an entry that moved to another view keeps its number, unless two look alike`() {
        look(row("a", "Anna"), row("b", "Ben"))
        assertEquals("the list was drawn anew", listOf(1, 2), look(row("p", "Anna"), row("q", "Ben")))
        look(row("r", "Delete"), row("s", "Delete"))
        assertEquals(listOf(5, 6), look(row("t", "Delete"), row("u", "Delete")))
    }

    @Test
    fun `another app and back, and a moment with nothing to read, change no number`() {
        look(row("a", "Anna"), row("b", "Ben"))
        assertEquals(listOf(3), look(row("a2", "Anna", app = "other")))
        look()
        assertEquals(listOf(1, 2), look(row("a", "Anna"), row("b", "Ben")))
    }

    @Test
    fun `a field keeps its number while its text changes, one without a view gets a new one`() {
        fun field(text: String) = "f" to element("Your answer", "app", "field").copy(states = listOf("\"$text\""))
        assertEquals(listOf(1), look(field("one")))
        assertEquals(listOf(1), look(field("two")))
        assertEquals(listOf(2), look(null to element("", "app", "item")))
        assertEquals(listOf(3), look(null to element("", "app", "item")))
    }

    @Test
    fun `it does not grow without end, and what it forgot is new again`() {
        look(row("a", "Anna"))
        repeat(20) { screen -> look(*Array(100) { row("$screen/$it", "Row $screen/$it") }) }
        val again = look(row("a", "Anna")).single()
        assertTrue("$again was never another's", again > 2_000)
    }

    /** The numbers of a screen with [rows], as it is read now. */
    private fun look(vararg rows: Pair<String?, PhoneElement>): List<Int> {
        val elements = rows.mapIndexed { index, (_, element) -> element.copy(path = listOf(0, index)) }
        val screen = PhoneScreen(1, elements.firstOrNull()?.app.orEmpty(), null, elements, keyboard = false)
        return numbers.lasting(screen) { rows[it.path.last()].first }.elements.map { it.number }
    }

    private fun row(view: String, label: String, app: String = "app") = view to element(label, app, "item")

    private fun element(label: String, app: String, role: String) =
        PhoneElement(0, role, label, emptyList(), setOf(PhoneAbility.Tap), PhoneBounds(0, 0, 10, 10), app, emptyList())
}
