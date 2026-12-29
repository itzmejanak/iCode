package dev.icode.mobile.domain.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What an app reports of its page beyond the part that shows, from trees as accessibility reports them. */
class PhoneBeyondTest {
    private val display = PhoneBounds(0, 0, 1000, 2000)

    /** A page of [parts], each 300 high, scrolled by [by]: what is not in view has its true top and an end cut off at the screen's. */
    private fun page(vararg parts: PhoneNode, by: Int = 0, className: String = "android.widget.ScrollView", scrollable: Boolean = true) = PhoneNode(
        className = className, scrollable = scrollable, bounds = display,
        children = parts.mapIndexed { index, part -> placed(part, index * 300 - by) },
    )

    private fun placed(node: PhoneNode, top: Int): PhoneNode {
        val shows = top < display.bottom && top + 300 > 0
        val bounds = if (node.bounds.empty) PhoneBounds(0, maxOf(top, 0), 1000, minOf(top + 300, display.bottom)) else node.bounds
        return node.copy(visible = shows, bounds = bounds, children = node.children.map { placed(it, top) })
    }

    private fun text(words: String) = PhoneNode("android.widget.TextView", text = words)
    private fun field(hint: String, holds: String? = null, secret: Boolean = false) = PhoneNode("android.widget.EditText", text = holds, hint = hint, editable = true, password = secret)
    private fun button(words: String) = PhoneNode("android.widget.Button", text = words, clickable = true)
    private fun filler(count: Int) = Array(count) { text("Line $it") }

    private fun window(root: PhoneNode, active: Boolean = true) = PhoneWindow(PhoneWindow.Kind.App, "com.form", "Form", active, root, display)
    private fun screen(vararg windows: PhoneWindow) = PhoneReading.screen(1, windows.toList(), display)
    private fun told(root: PhoneNode) = PhoneReading.text(screen(window(root))).substringAfter("Further down", "")

    @Test
    fun `fields, choices and buttons further down are told with the words before them, and nothing else`() {
        val root = page(
            *filler(7), text("Name"), field("Your answer"), text("A long story"), text("Age"), field("Your answer", "42"),
            PhoneNode("android.widget.CheckBox", text = "I agree", checkable = true), PhoneNode("android.widget.TextView", text = "Terms", clickable = true), button("Send"), text("The end"),
        )
        assertEquals(
            """
            , an act on one of these brings it into view:
            [9] text "Name"
            [10] field "Your answer" · empty · type
            [12] text "Age"
            [13] field "Your answer" · "42" · type
            [14] checkbox "I agree" · unchecked · tap
            [16] button "Send" · tap
            """.trimIndent(),
            told(root),
        )
    }

    @Test
    fun `what lies above, beside, or outside anything that scrolls is not further down`() {
        val beside = field("Beside").copy(bounds = PhoneBounds(1000, 2100, 2000, 2400))
        assertEquals("", told(page(field("Above"), *filler(9), by = 900)))
        assertEquals("", told(page(*filler(8), beside)))
        assertEquals("", told(page(*filler(8), field("Hidden"), className = "android.widget.FrameLayout", scrollable = false)))
        assertTrue(told(page(*filler(8), field("On the page"), className = "android.webkit.WebView", scrollable = false)).contains("On the page"))
    }

    @Test
    fun `a password further down is never read out`() {
        val told = told(page(*filler(8), field("Password", "hunter2", secret = true)))
        assertTrue(told, "field \"Password\" · password" in told)
        assertFalse(told, "hunter2" in told)
    }

    @Test
    fun `behind a dialog or another window nothing is told of`() {
        val page = page(*filler(8), field("Behind"))
        val dialog = PhoneNode("android.app.Dialog", dialog = true, bounds = PhoneBounds(100, 500, 900, 1500), children = listOf(button("OK").copy(bounds = PhoneBounds(200, 1300, 800, 1400))))
        assertEquals("", told(PhoneNode(bounds = display, children = listOf(page, dialog))))
        val popup = PhoneNode(bounds = PhoneBounds(100, 500, 900, 1500), children = listOf(button("OK").copy(bounds = PhoneBounds(200, 1300, 800, 1400))))
        assertTrue(screen(window(popup), window(page, active = false)).below.isEmpty())
    }

    @Test
    fun `a long form is told in part, and the rest counted`() {
        val told = told(page(*filler(7), *Array(60) { button("Choice $it") }))
        assertEquals(PhoneBeyond.MAX_LISTED, told.lines().count { "Choice" in it })
        assertTrue(told, told.endsWith("(20 more further down: scroll)"))
    }

    @Test
    fun `a control keeps its number when it comes into view, and those in view are numbered first`() {
        val views = HashMap<List<Int>, Any>()
        val numbers = PhoneNumbers<Any>()
        fun read(by: Int): PhoneScreen {
            val parts = (0..11).flatMap { listOf(text("Question $it"), field("Your answer")) }
            val screen = screen(window(PhoneNode(bounds = display, children = listOf(page(*parts.toTypedArray(), by = by), button("Next").copy(bounds = PhoneBounds(0, 1900, 1000, 2000))))))
            return numbers.lasting(screen) { views.getOrPut(it.path) { Any() } }
        }
        val before = read(by = 0)
        assertEquals("what is in view comes first", (1..before.elements.size).toList(), before.elements.map { it.number })
        val after = read(by = 1500)
        val came = before.below.associateBy { it.path }.let { was -> after.elements.mapNotNull { now -> was[now.path]?.let { it.number to now.number } } }
        assertEquals("from the question just in view to the one after next", 5, came.size)
        came.forEach { (was, now) -> assertEquals(was, now) }
        assertEquals("and back again", before.elements.map { it.number }, read(by = 0).elements.map { it.number })
    }

    @Test
    fun `a field scrolled off the top is still known, and not told of again`() {
        val screen = screen(window(page(text("Name"), field("Your answer"), *filler(9), by = 900)))
        assertEquals(listOf("Name", "Your answer", "Line 0"), screen.above.map { it.label })
        assertEquals("Your answer", screen.element(screen.above[1].number)?.label)
        assertFalse(PhoneReading.text(screen).contains("Your answer"))
    }

    @Test
    fun `a menu that hangs on an empty box at the end of the page is in view`() {
        val menu = PhoneNode("android.view.View", bounds = PhoneBounds(200, 400, 800, 900), children = listOf(button("Copy link").copy(bounds = PhoneBounds(200, 400, 800, 500))))
        val hook = PhoneNode("android.view.View", visible = false, bounds = PhoneBounds(0, 3000, 1000, 3000), children = listOf(menu))
        val web = PhoneNode("android.webkit.WebView", bounds = display, children = listOf(button("Share").copy(bounds = PhoneBounds(0, 0, 1000, 100)), hook))
        val screen = screen(window(web))
        assertEquals(listOf("Share", "Copy link"), screen.elements.filter { it.role == "button" }.map { it.label })
        assertTrue(screen.beyond.isEmpty())
    }
}
