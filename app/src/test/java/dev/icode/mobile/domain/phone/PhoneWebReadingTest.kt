package dev.icode.mobile.domain.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Chrome 159 hands over, as seen on the test phone (docs/phone-control-engine.md, D6 and D7). */
class PhoneWebReadingTest {
    @Test
    fun `fields and choices carry the name Chrome keeps apart`() {
        val lines = read(
            node("EditText") { copy(text = "", hint = "", supplement = "Your role", editable = true) },
            node("RadioButton") { copy(text = "", supplement = "Weekly", checkable = true, clickable = true) },
            node("CheckBox") { copy(text = "", supplement = "I agree", checkable = true, clickable = true) },
        )
        assertEquals(listOf("""[1] field "Your role" · empty · type""", """[2] radio "Weekly" · unchecked · tap""", """[3] checkbox "I agree" · unchecked · tap"""), lines)
    }

    @Test
    fun `a name is told once, and one that adds something beside the text`() {
        val lines = read(
            node("Button") { copy(text = "Free", supplement = "Plan Free", clickable = true) },
            node("Button") { copy(text = "Save draft", supplement = "Save", clickable = true) },
            node("Button") { copy(text = "Send", supplement = "Goes to everyone", clickable = true) },
            node("Button") { copy(text = "Next", clickable = true) },
        )
        assertEquals(listOf("Plan Free", "Save draft", "Send · Goes to everyone", "Next"), lines.map { it.substringAfter('"').substringBefore('"') })
    }

    @Test
    fun `what a field holds is never told as its name, nor a password's anything`() {
        val lines = read(
            node("EditText") { copy(text = "Asha", hint = "Full name", supplement = "Name", editable = true) },
            node("EditText") { copy(text = "secret", supplement = "Password", editable = true, password = true) },
        )
        assertEquals(listOf("""[1] field "Name" · "Asha" · type""", """[2] field "Password" · password · type"""), lines)
    }

    @Test
    fun `the empty place of Chrome's progress bar is not a page that loads`() {
        val place = "com.android.chrome:id/toolbar_progress_bar_container"
        assertFalse(PhoneWeb.loads("android.widget.FrameLayout", place, null, progress = null, children = 1, childLoads = false))
        assertTrue(PhoneWeb.loads("android.widget.FrameLayout", place, null, progress = null, children = 1, childLoads = true))
    }

    @Test
    fun `a bar that is under way loads, a full one does not`() {
        assertTrue(PhoneWeb.loads("android.widget.ProgressBar", null, null, progress = 0.4f, children = 0, childLoads = false))
        assertTrue(PhoneWeb.loads("android.widget.ProgressBar", null, null, progress = null, children = 0, childLoads = false))
        assertFalse(PhoneWeb.loads("android.widget.ProgressBar", null, null, progress = 1f, children = 0, childLoads = false))
        assertTrue(PhoneWeb.loads("android.view.View", null, "progressbar", progress = null, children = 0, childLoads = false))
        assertTrue(PhoneWeb.loads("android.view.View", "app:id/loading_indicator", null, progress = null, children = 0, childLoads = false))
        assertFalse(PhoneWeb.loads("android.view.View", "app:id/title", null, progress = null, children = 0, childLoads = false))
    }

    @Test
    fun `the dialog a page shows is found, the last one drawn, and one that is hidden is none`() {
        val box = PhoneBounds(0, 0, 100, 100)
        fun node(vararg children: PhoneNode, dialog: Boolean = false, visible: Boolean = true) =
            PhoneNode(className = "android.view.View", bounds = box, dialog = dialog, visible = visible, children = children.toList())
        assertTrue(PhoneWeb.isDialog("android.app.Dialog", null) && PhoneWeb.isDialog("android.view.View", "alertDialog"))
        assertFalse(PhoneWeb.isDialog("android.view.View", "button"))
        assertNull(PhoneWeb.dialog(node(node(), node(dialog = true, visible = false)), listOf(0)))
        assertEquals(listOf(0, 2, 0), PhoneWeb.dialog(node(node(dialog = true), node(), node(node(dialog = true))), listOf(0)))
    }

    private fun read(vararg nodes: PhoneNode): List<String> {
        val page = PhoneNode(className = "android.webkit.WebView", bounds = PhoneBounds(0, 0, 100, 1000), children = nodes.toList())
        val root = PhoneNode(className = "android.widget.FrameLayout", bounds = PhoneBounds(0, 0, 100, 1000), children = listOf(page))
        return PhoneReading.screen(1, listOf(PhoneWindow(PhoneWindow.Kind.App, "com.android.chrome", "Form", active = true, root = root)))
            .elements.filter { it.role != "web page" }.mapIndexed { index, element -> PhoneReading.line(element.copy(number = index + 1)) }
    }

    private var next = 0

    private fun node(kind: String, block: PhoneNode.() -> PhoneNode) =
        PhoneNode(className = "android.widget.$kind", bounds = PhoneBounds(0, next * 50, 100, next++ * 50 + 40)).block()
}
