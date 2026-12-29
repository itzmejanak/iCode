package dev.icode.mobile.domain.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneTargetTest {
    @Test
    fun `a control that moved far is the same control`() {
        val was = element("field", "What went well?", top = 1441)
        val now = was.copy(bounds = PhoneBounds(36, 1724, 1043, 1773))
        assertTrue(PhoneTarget.still(was, now, screen(was), screen(now)))
    }

    @Test
    fun `a view that a list handed to another row is not`() {
        val anna = element("item", "Anna · Today")
        val ben = anna.copy(label = "Ben · Today")
        assertFalse(PhoneTarget.still(anna, ben, screen(anna), screen(ben)))
        // "Reminder" names neither row, as both are called so.
        val call = element("item", "Reminder · call Anna")
        val pay = element("item", "Reminder · pay the rent", index = 2)
        assertFalse(PhoneTarget.still(call, call.copy(label = pay.label), screen(call, pay), screen(call.copy(label = pay.label))))
        assertFalse(PhoneTarget.still(element("item", "Item 1"), element("item", "Item 10"), screen(element("item", "Item 1")), screen(element("item", "Item 10"))))
    }

    @Test
    fun `a time, a count or a choice may change, the name may not`() {
        val chat = element("item", "Anna · 3 new · 12:01")
        val later = chat.copy(label = "Anna · 4 new · 12:02")
        assertTrue(PhoneTarget.still(chat, later, screen(chat), screen(later)))
        val list = element("dropdown", "Choose · Country")
        val chosen = list.copy(label = "Nepal · Country")
        assertTrue(PhoneTarget.still(list, chosen, screen(list), screen(chosen)))
        assertFalse(PhoneTarget.still(list, list.copy(label = "Choose · Language"), screen(list), screen(list.copy(label = "Choose · Language"))))
    }

    @Test
    fun `a field whose name goes once it is filled is the same, one with another name is not`() {
        val email = element("field", "Email")
        assertTrue(PhoneTarget.still(email, email.copy(label = ""), screen(email), screen(email.copy(label = ""))))
        assertFalse(PhoneTarget.still(email, email.copy(label = "Phone"), screen(email), screen(email.copy(label = "Phone"))))
        assertFalse(PhoneTarget.still(email, email.copy(role = "button"), screen(email), screen(email.copy(role = "button"))))
    }

    @Test
    fun `gone, it is looked for by what it is, and taken only when there is exactly one`() {
        val save = element("button", "Save", index = 1)
        val other = element("button", "Save", index = 2, top = 900)
        val moved = save.copy(path = listOf(0, 7), bounds = PhoneBounds(36, 1500, 110, 1548))
        assertEquals(moved, PhoneTarget.elsewhere(save, screen(save), screen(moved, element("button", "Cancel", index = 3))))
        assertNull(PhoneTarget.elsewhere(save, screen(save), screen(moved, other)))
        // There were two: the one that is left may be the other one.
        assertNull(PhoneTarget.elsewhere(save, screen(save, other), screen(moved)))
        assertNull(PhoneTarget.elsewhere(save, screen(save), screen(element("button", "Cancel"))))
        assertNull(PhoneTarget.elsewhere(element("field", ""), screen(element("field", "")), screen(element("field", ""))))
    }

    @Test
    fun `it is touched where nothing lies over it`() {
        val field = element("field", "Anything else?", index = 1, top = 2280, height = 100)
        assertEquals(PhonePoint(539.5f, 2330f), PhoneTarget.point(field, screen(field)))
        val bar = element("button", "Submit", index = 2, top = 2320, height = 100)
        val free = PhoneTarget.point(field, screen(field, bar))
        assertNotNull(free)
        assertTrue("$free", free!!.y < 2320f)
        val all = element("button", "Submit", index = 2, top = 2200, height = 200)
        assertNull(PhoneTarget.point(field, screen(field, all)))
        assertNull(PhoneTarget.point(field.copy(bounds = PhoneBounds(0, 0, 0, 0)), screen(field)))
    }

    @Test
    fun `what is around it, in it, behind it or takes no touch covers nothing`() {
        val button = element("button", "Buy", index = 3)
        val row = button.copy(path = listOf(0), label = "Row", bounds = PhoneBounds(0, 0, 1080, 2000))
        val inner = button.copy(path = listOf(0, 3, 0), label = "Icon")
        val behind = element("item", "Backdrop", index = 1, top = 0, height = 2300)
        val words = element("text", "Only 3 left", index = 4).copy(abilities = emptySet())
        val list = element("list", "", index = 5).copy(abilities = setOf(PhoneAbility.Scroll))
        assertEquals(PhoneTarget.point(button, screen(button)), PhoneTarget.point(button, screen(row, button, inner, behind, words, list)))
    }

    @Test
    fun `a page's real controls are told to click, what may listen to the finger alone is touched`() {
        listOf("button", "link", "checkbox", "radio").forEach { assertTrue(it, PhoneTarget.told(element(it, "Save"))) }
        listOf("item", "image", "text", "dropdown").forEach { assertFalse(it, PhoneTarget.told(element(it, "Pro"))) }
        assertFalse("opens a list", PhoneTarget.told(element("button", "Plan").copy(states = listOf("collapsed"))))
        assertFalse("not a page's", PhoneTarget.told(element("button", "Save").copy(inWeb = false)))
    }

    @Test
    fun `a finger follows the control it was meant for`() {
        val was = PhoneBounds(100, 200, 300, 260)
        assertEquals("further down", PhonePoint(120f, 510f), PhoneTarget.followed(120, 210, was, PhoneBounds(100, 500, 300, 560)))
        assertEquals("cut off by the edge, still under the finger", PhonePoint(120f, 250f), PhoneTarget.followed(120, 250, was, PhoneBounds(100, 230, 300, 260)))
        assertEquals("cut off where the finger was", PhonePoint(200f, 245f), PhoneTarget.followed(120, 210, was, PhoneBounds(100, 230, 300, 260)))
    }

    private fun element(role: String, label: String, index: Int = 0, top: Int = 300, height: Int = 41) = PhoneElement(
        number = index + 1, role = role, label = label, states = emptyList(),
        abilities = setOf(if (role == "field") PhoneAbility.Type else PhoneAbility.Tap),
        bounds = PhoneBounds(36, top, 1043, top + height), app = "com.android.chrome", path = listOf(0, index), inWeb = true,
    )

    private fun screen(vararg elements: PhoneElement) = PhoneScreen(1, "com.android.chrome", "Form", elements.toList(), keyboard = false)
}
