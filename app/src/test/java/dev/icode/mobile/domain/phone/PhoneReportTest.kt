package dev.icode.mobile.domain.phone

import dev.icode.mobile.domain.phone.PhoneReport.Whose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What proves an act, and how long it is waited for. */
class PhoneReportTest {
    private class View(val parent: View? = null, val clickable: Boolean = false)

    private val page = View(clickable = true)
    private val row = View(page, clickable = true)
    private val label = View(row)
    private val button = View(row, clickable = true)
    private val icon = View(button)
    private val other = View(page, clickable = true)

    @Test
    fun `a press on the control, on what is in it, or on the row of a plain text is its own`() {
        assertEquals(Whose.Own, whose(button, button))
        assertEquals(Whose.Own, whose(icon, button))
        assertEquals(Whose.Own, whose(row, label))
    }

    @Test
    fun `a press on a neighbour, on the row around a button or on the page around is another's`() {
        assertEquals(Whose.Another, whose(other, button))
        assertEquals(Whose.Another, whose(row, button))
        assertEquals(Whose.Another, whose(page, row))
        assertEquals(Whose.Another, whose(page, label))
        assertEquals("its view is gone by now", Whose.Unknown, whose(null, button))
    }

    @Test
    fun `reported early, only the calm after it is waited for`() {
        assertEquals("no report yet", 280L, left(now = 40, answered = null))
        assertEquals("reported at 40, still at 100", 50L, left(now = 100, answered = 40))
        assertEquals(0L, left(now = 150, answered = 40))
        assertEquals("a change after it is let finish", 80L, left(now = 160, last = 130, answered = 40))
    }

    @Test
    fun `a click that comes late is not taken for calm before it`() {
        // The finger moved the focus at 20 and all was still; the page's click came at 330.
        assertEquals(170L, left(now = 150, last = 20, answered = null))
        assertEquals(110L, left(now = 330, last = 20, answered = 330))
    }

    @Test
    fun `never reported, it ends with the limit, or with the calm after what changed`() {
        assertEquals(0L, left(now = 320, answered = null))
        assertEquals(60L, left(now = 330, last = 280, answered = null))
        assertEquals("a screen that never rests", 0L, left(now = 1_100, last = 1_099, answered = 40))
        assertEquals(20L, left(now = 1_080, last = 1_079, answered = 40))
    }

    @Test
    fun `a key that leads to another window is not over while the old one still moves`() {
        val limits = PhoneProving.Limits(start = 160, quiet = 110, cap = 1_100, answer = 1_000)
        assertEquals("the app that leaves changes, no window yet", 800L, PhoneProving.left(1_200, 1_000, 990, 1_050, null, limits))
        assertEquals("the window came at 300", 110L, PhoneProving.left(1_300, 1_000, 990, 1_300, 1_300, limits))
        assertEquals(0L, PhoneProving.left(1_410, 1_000, 990, 1_300, 1_300, limits))
        assertEquals("none ever came", 0L, PhoneProving.left(2_000, 1_000, 990, 1_050, null, limits))
    }

    @Test
    fun `without a report to wait for it is as it was`() {
        val limits = PhoneProving.Limits(start = 160, quiet = 110, cap = 1_100)
        assertEquals(160L, PhoneProving.left(1_000, 1_000, 990, 980, null, limits))
        assertEquals(0L, PhoneProving.left(1_160, 1_000, 990, 980, null, limits))
        assertEquals(10L, PhoneProving.left(1_150, 1_000, 990, 1_050, null, limits))
        assertEquals("a plain look only waits for calm", 0L, PhoneProving.left(1_000, 1_000, 0, 880, null, limits))
    }

    @Test
    fun `its own report proves a press, another's disproves it whatever changed, else the screen is looked at`() {
        fun proof(vararg whose: Whose, changed: Boolean) = PhoneProving.proof(whose.map { PhoneReport(1, it) }) { changed }
        assertEquals(PhoneProof.Reported, PhoneProving.proof(listOf(PhoneReport(1, Whose.Own))) { error("Not looked at") })
        assertEquals("a label passes its press on", PhoneProof.Reported, proof(Whose.Another, Whose.Own, changed = false))
        assertEquals(PhoneProof.None, proof(Whose.Another, changed = true))
        assertEquals(PhoneProof.Seen, proof(Whose.Unknown, changed = true))
        assertEquals(PhoneProof.Seen, proof(changed = true))
        assertEquals(PhoneProof.None, proof(changed = false))
    }

    @Test
    fun `a screen answers with what it shows, not by sliding in`() {
        val at = screen(element("Notes", 48, 156), element("Deaf", 48, 397))
        val sliding = screen(element("Notes", 1001, 216), element("Deaf", 1001, 457))
        assertFalse(PhoneProving.answered(at, at.copy(id = 2)))
        assertFalse("the window came in from the side", PhoneProving.answered(sliding, at))
        assertTrue("one of them moved", PhoneProving.answered(at, screen(element("Notes", 48, 156), element("Deaf", 48, 500))))
        assertTrue(PhoneProving.answered(at, screen(element("Notes", 48, 156), element("Sent", 48, 397))))
        assertTrue(PhoneProving.answered(at, screen(element("Notes", 48, 156))))
        assertTrue(PhoneProving.answered(at, at.copy(title = "Popup")))
    }

    @Test
    fun `an act that is not confirmed says so, and where the press went`() {
        fun said(proof: PhoneProof, instead: String? = null) = PhoneStepOutcome.Acted("Tapped", proof, instead).format()
        assertEquals("Tapped", said(PhoneProof.Reported))
        assertEquals("Tapped", said(PhoneProof.Seen))
        assertTrue(said(PhoneProof.None), said(PhoneProof.None).startsWith("Tapped, but not confirmed: the phone reported no press"))
        assertTrue("“First row”" in said(PhoneProof.None, instead = "First row"))
        assertFalse("“”" in said(PhoneProof.None, instead = ""))
    }

    private fun screen(vararg elements: PhoneElement) = PhoneScreen(1, "app", "Screen", elements.toList(), keyboard = false)

    private fun element(label: String, left: Int, top: Int) =
        PhoneElement(top, "button", label, emptyList(), setOf(PhoneAbility.Tap), PhoneBounds(left, top, 1080, top + 100), "app", listOf(0, top))

    private fun whose(source: View?, target: View) = PhoneProving.whose(source, target, View::parent, View::clickable)

    /** An act at 0, waited for from then on. */
    private fun left(now: Long, last: Long = -1, answered: Long?) =
        PhoneProving.left(T + now, T, T, T + last, answered?.let { T + it }, PhoneProving.Limits(start = 160, quiet = 110, cap = 1_100, answer = 320))

    private companion object {
        const val T = 5_000L
    }
}
