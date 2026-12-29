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
        look()
        assertEquals("drawn anew meanwhile", listOf(1, 2), look(row("p", "Anna"), row("q", "Ben")))
    }

    @Test
    fun `seen longer ago, a control has to say all it said`() {
        look(row("a", "Anna · hello"), row("b", "Ben"))
        look(row("b", "Ben"))
        assertEquals("another chat with an Anna, for all iCode knows", listOf(3, 2), look(row("a", "Anna · see you"), row("b", "Ben")))
    }

    @Test
    fun `a drop-down keeps its number while its list lies over it and its choice changes`() {
        fun set(label: String) = "s" to element(label, "app", "dropdown")
        look(set("Choose · Country"), row("b", "Ben"))
        look(row("o", "Nepal", app = "list"))
        assertEquals(listOf(1, 2), look(set("Nepal · Country"), row("b", "Ben")))
        look(row("o", "Large", app = "list"))
        assertEquals("another one's view", listOf(5, 2), look(set("Large · Size"), row("b", "Ben")))
        look(row("o", "Large", app = "list"))
        assertEquals("which of two is not known", listOf(6, 7), look(set("Small · Size"), "t" to element("Large · Size", "app", "dropdown")).take(2))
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
    fun `a button that every row has goes with its row, not with the view`() {
        fun list(vararg people: Pair<String, String>) = people.flatMapIndexed { row, (view, person) ->
            listOf("t$view" to line(row, 0, person, "text"), "b$view" to line(row, 1, "Follow", "button"))
        }.toTypedArray()
        assertEquals(listOf(1, 2, 3, 4, 5, 6), look(*list("a" to "Person 1", "b" to "Person 2", "c" to "Person 3")))
        assertEquals("scrolled: the first row's views now show the fourth", listOf(3, 4, 5, 6, 7, 8), look(*list("b" to "Person 2", "c" to "Person 3", "a" to "Person 4")))
        assertEquals("other people in the same places", listOf(9, 10, 11, 12, 13, 14), look(*list("b" to "Person 12", "c" to "Person 13", "a" to "Person 14")))
        assertEquals("only one of them left", listOf(9, 10), look(*list("b" to "Person 12")))
    }

    @Test
    fun `a count that goes up in its row leaves the row's buttons as they are`() {
        fun cart(rice: Int, salt: Int) = listOf("Rice" to rice, "Salt" to salt).flatMapIndexed { row, (what, count) ->
            listOf("t$what" to line(row, 0, what, "text"), "n$what" to line(row, 1, "$count", "text"), "p$what" to line(row, 2, "+", "button"))
        }.toTypedArray()
        val plus = look(*cart(1, 4)).let { it[2] to it[5] }
        assertEquals(plus, look(*cart(2, 4)).let { it[2] to it[5] })
        assertEquals(plus, look(*cart(2, 2)).let { it[2] to it[5] })
    }

    @Test
    fun `look-alikes with no words around them are told apart by their place alone`() {
        fun icons(vararg views: Pair<String, Int>) = views.map { (view, top) -> view to line(top, 0, "Like", "button").copy(bounds = PhoneBounds(0, top, 10, top + 10)) }.toTypedArray()
        assertEquals(listOf(1, 2), look(*icons("a" to 0, "b" to 50)))
        assertEquals("nothing moved", listOf(1, 2), look(*icons("a" to 0, "b" to 50)))
        assertEquals("scrolled: whose they are now, nobody can say", listOf(3, 4), look(*icons("b" to 0, "a" to 50)))
    }

    @Test
    fun `rows that all say the same are told apart by their place, and a time that differs is another row`() {
        fun trips(vararg rows: Triple<String, Int, String>) = rows.flatMapIndexed { row, (view, top, time) ->
            listOf("t$view" to line(row, 0, "Bus", "text"), "n$view" to line(row, 1, time, "text"), "b$view" to line(row, 2, "Book", "button").copy(bounds = PhoneBounds(0, top, 10, top + 10)))
        }.toTypedArray()
        val first = look(*trips(Triple("a", 0, "12:30"), Triple("b", 50, "12:45")))
        val later = look(*trips(Triple("b", 0, "12:45"), Triple("a", 50, "13:00")))
        assertEquals("moved up", first[5], later[2])
        assertTrue("12:30 is not 13:00", later[5] !in first)
        fun lines(bus: String, top: Int) = arrayOf("t" to line(0, 0, "Bus", "text"), "n" to line(0, 1, bus, "text"), "b" to line(0, 2, "Book", "button").copy(bounds = PhoneBounds(0, top, 10, top + 10)), "tt" to line(1, 0, "Train", "text"), "tb" to line(1, 1, "Book", "button"))
        val bus = look(*lines("12:30", 0))[2]
        assertEquals("where it stands, a number may change", bus, look(*lines("12:35", 0))[2])
        assertTrue("moved, it is another bus", look(*lines("13:30", 50))[2] != bus)
        val alike = look(*trips(Triple("p", 0, "now"), Triple("q", 50, "now")))
        assertTrue("which is which, nobody can say", look(*trips(Triple("q", 0, "now"), Triple("p", 50, "now"))).let { it[2] !in alike && it[5] !in alike })
    }

    @Test
    fun `the fields of a form keep their numbers when it scrolls and a message appears`() {
        val answer = { place: Int, top: Int, web: Boolean -> line(0, place, "Your answer", "field").copy(path = listOf(0, place), bounds = PhoneBounds(0, top, 10, top + 10), inWeb = web) }
        val words = { place: Int, text: String -> element(text, "app", "text").copy(path = listOf(0, place)) }
        val plain = look("t" to words(0, "Survey"), "q1" to words(1, "Name"), "f1" to answer(2, 20, false), "q2" to words(3, "City"), "f2" to answer(4, 40, false))
        assertEquals("the title is off the screen", plain.drop(1), look("q1" to words(1, "Name"), "f1" to answer(2, 10, false), "q2" to words(3, "City"), "f2" to answer(4, 30, false)))

        fun card(row: Int, question: String?, top: Int, error: Boolean = false) = listOfNotNull(
            question?.let { "wq$row" to line(row, 0, it, "text").copy(inWeb = true) },
            "wf$row" to line(row, 1, "Your answer", "field").copy(inWeb = true, bounds = PhoneBounds(0, top, 10, top + 10)),
            ("we$row" to line(row, 2, "Required", "text").copy(inWeb = true)).takeIf { error },
        )
        val page = look(*(card(0, "Name", 0) + card(1, "City", 50)).toTypedArray())
        val moved = look(*(card(0, null, -5) + card(1, "City", 45, error = true)).toTypedArray())
        assertEquals("its question is above the edge", page[1], moved[0])
        assertEquals("a message came", page[3], moved[2])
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
        val elements = rows.mapIndexed { index, (_, element) -> element.copy(path = element.path.ifEmpty { listOf(0, index) }) }
        val screen = PhoneScreen(1, elements.firstOrNull()?.app.orEmpty(), null, elements, keyboard = false)
        return numbers.lasting(screen) { element -> rows[elements.indexOf(element)].first }.elements.map { it.number }
    }

    private fun row(view: String, label: String, app: String = "app") = view to element(label, app, "item")

    /** What is at [place] in list row [row]. */
    private fun line(row: Int, place: Int, label: String, role: String) = element(label, "app", role).copy(path = listOf(0, 0, row, place))

    private fun element(label: String, app: String, role: String) =
        PhoneElement(0, role, label, emptyList(), setOf(PhoneAbility.Tap), PhoneBounds(0, 0, 10, 10), app, emptyList())
}
