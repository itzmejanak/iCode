package dev.icode.mobile.domain.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which control some words mean: just the one that says them, never one that only comes near. */
class PhoneWordsTest {
    private val tap = setOf(PhoneAbility.Tap)
    private val type = setOf(PhoneAbility.Type)

    @Test
    fun `none, one and two that say it`() {
        val screen = screen(button(1, "Save"), button(2, "Follow"), button(3, "Follow"), text(4, "Cancel"))
        assertEquals(listOf(1), meant("save ", screen))
        assertEquals(listOf(2, 3), meant("Follow", screen))
        assertEquals("a text that takes no tap is not meant", emptyList<Int>(), meant("Cancel", screen))
    }

    @Test
    fun `what only comes near is not meant, but told`() {
        val screen = screen(button(1, "Save as draft"), button(2, "Autosave"), button(3, "Send"))
        assertEquals(emptyList<Int>(), meant("Save", screen))
        assertEquals("Nothing to tap says “Save”, only [1] Save as draft comes near", PhoneWords.why("Save", screen, tap))
        assertEquals("Nothing to tap says “Buy”", PhoneWords.why("Buy", screen, tap))
        assertEquals("2 controls say “Go”: [1] Go, [2] Go. Give the number of the one that is meant", PhoneWords.why("Go", screen(button(1, "Go"), button(2, "Go")), tap))
    }

    @Test
    fun `a part of a row names it, and one that says nothing else goes first`() {
        val row = element(1, "item", "Alice · See you at 5 · 10:30", tap)
        assertEquals(listOf(1), meant("Alice", screen(row, element(2, "item", "Bob · Hi Alice", tap))))
        assertEquals(listOf(3), meant("Alice", screen(row, button(3, "Alice"))))
    }

    @Test
    fun `signs are read as people write them`() {
        assertEquals(listOf(1), meant("Don't allow", screen(button(1, "Don’t allow"))))
        assertEquals(listOf(1), meant("Search", screen(button(1, "Search…"))))
        assertEquals(listOf(1), PhoneWords.meant("Email", screen(field(1, "Email *")), type).map { it.number })
    }

    @Test
    fun `the inner one of two that lie in each other`() {
        val outer = element(1, "item", "Dark theme", tap).copy(path = listOf(0, 1))
        val inner = element(2, "switch", "Dark theme", tap).copy(path = listOf(0, 1, 3))
        assertEquals(listOf(2), meant("Dark theme", screen(outer, inner)))
    }

    @Test
    fun `a field is meant by the question before it, up to the next thing that can be touched`() {
        val screen = screen(text(1, "First question"), text(2, "Required"), field(3, "Your answer"), text(4, "Second question"), field(5, "Your answer"))
        assertEquals(listOf(3), typed("First question", screen))
        assertEquals(listOf(5), typed("Second question", screen))
        assertEquals(listOf(3, 5), typed("Your answer", screen))
        assertEquals("a heading is nothing to tap", emptyList<Int>(), meant("First question", screen))
    }

    @Test
    fun `the only field there is may say more, and never when there are two`() {
        assertEquals(listOf(1), typed("Search", screen(field(1, "Search apps and games"))))
        assertEquals("another word", emptyList<Int>(), typed("Name", screen(field(1, "Username"))))
        assertEquals(emptyList<Int>(), typed("Name", screen(field(1, "First name"), field(2, "City"))))
        val bar = field(1, "Search or type URL")
        assertEquals("the browser's own field is not the page's", listOf(2), typed("Search", screen(bar, field(2, "Search the shop").copy(inWeb = true))))
    }

    @Test
    fun `what is only read is a field first, or else what has the words in it`() {
        val screen = screen(text(1, "Email"), field(2, "Email"), text(3, "Order number: 12345"), text(4, "Total 5"), text(5, "Total 7"))
        fun read(words: String) = PhoneWords.meant(words, screen, emptySet()).map { it.number }
        assertEquals(listOf(2), read("Email"))
        assertEquals(listOf(3), read("order number"))
        assertEquals(listOf(4, 5), read("Total"))
        assertEquals("Nothing says “Name”", PhoneWords.why("Name", screen, emptySet()))
    }

    @Test
    fun `one further down is meant too, and a terminal never`() {
        assertEquals(listOf(9), meant("Send", screen(button(1, "Back")).copy(below = listOf(button(9, "Send")))))
        assertEquals(emptyList<Int>(), typed("bash", screen(field(1, "bash").copy(terminal = true))))
    }

    @Test
    fun `what has appeared is read as whole words, and not in a field`() {
        val screen = screen(text(1, "Not saved yet"), text(2, "Your order was placed, thanks"), field(3, "Results")).copy(title = "Checkout")
        assertEquals(2, PhoneWords.shown("order was placed", screen)?.number)
        assertNull(PhoneWords.shown("save", screen))
        assertNull(PhoneWords.shown("Results", screen))
        assertEquals("letters that are words by themselves", 1, PhoneWords.shown("完成", screen(text(1, "订单已完成")))?.number)
        assertNull("not in view", PhoneWords.shown("Total", screen.copy(below = listOf(text(9, "Total")))))
    }

    @Test
    fun `a drop-down says its choice first`() {
        val size = element(1, "dropdown", "Large · Size", tap)
        assertTrue(PhoneWords.chosen("large", size))
        assertTrue(!PhoneWords.chosen("Size", size))
        assertTrue(PhoneWords.chosen("Large", element(1, "button", "Size · Large", tap)))
    }

    private fun meant(words: String, screen: PhoneScreen) = PhoneWords.meant(words, screen, tap).map { it.number }

    private fun typed(words: String, screen: PhoneScreen) = PhoneWords.meant(words, screen, type).map { it.number }

    private fun screen(vararg elements: PhoneElement) = PhoneScreen(1, "com.chat", null, elements.toList(), keyboard = false)

    private fun button(number: Int, label: String) = element(number, "button", label, tap)

    private fun text(number: Int, label: String) = element(number, "text", label, emptySet())

    private fun field(number: Int, label: String) = element(number, "field", label, setOf(PhoneAbility.Tap, PhoneAbility.Type))

    private fun element(number: Int, role: String, label: String, abilities: Set<PhoneAbility>) =
        PhoneElement(number, role, label, emptyList(), abilities, PhoneBounds(0, number * 100, 100, number * 100 + 80), "com.chat", listOf(0, number))
}
