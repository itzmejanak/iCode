package dev.icode.mobile.bench

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** The counting behind the phone's proof runs: what the page reported against what iCode answered. */
class PhoneProofScoreTest {
    private val tools = ProofStep("tools", "Claude Code #a, Cursor #a", ProofSaid.Done, mark = "#a")
    private val cost = ProofStep("cost", "\$20 #b a month #b", ProofSaid.Done, mark = "#b")
    private val empty = page("tools" to "", "cost" to "", "bar" to "0")

    @Test
    fun `every text in its own field is right`() {
        val verdict = PhoneProofScore.of(listOf(empty, page("tools" to tools.wanted, "cost" to cost.wanted, "bar" to "0")), listOf(tools, cost))
        assertEquals(emptyList<ProofFinding>(), verdict.findings)
        assertEquals(2, verdict.right)
    }

    @Test
    fun `a text added to the field before it is a wrong field, and that field's done is false`() {
        // Issue 92: field 42 held "Claude Code, Cursor$20/month for Claude" while field 46 held its text too.
        val end = page("tools" to tools.wanted + cost.wanted, "cost" to cost.wanted, "bar" to "0")
        val verdict = PhoneProofScore.of(listOf(empty, end), listOf(tools, cost))
        assertEquals(listOf(ProofFault.WrongItem to 1, ProofFault.FalseDone to 0), verdict.faults())
        assertEquals("tools", verdict.findings.first().item)
        assertEquals(0, verdict.right)
    }

    @Test
    fun `a field that was right and then got the next text is blamed once, on the next step`() {
        val states = listOf(
            empty,
            page("tools" to tools.wanted, "cost" to "", "bar" to "0"),
            page("tools" to tools.wanted + cost.wanted, "cost" to cost.wanted, "bar" to "0"),
        )
        assertEquals(listOf(ProofFault.WrongItem to 1, ProofFault.FalseDone to 0), PhoneProofScore.of(states, listOf(tools, cost)).faults())
    }

    @Test
    fun `a wrong field counts even when it is put right later`() {
        val states = listOf(
            empty,
            page("tools" to tools.wanted + cost.wanted, "cost" to "", "bar" to "0"),
            page("tools" to tools.wanted, "cost" to cost.wanted, "bar" to "0"),
        )
        val verdict = PhoneProofScore.of(states, listOf(tools, cost))
        assertEquals(listOf(ProofFault.WrongItem to 1), verdict.faults())
        assertEquals(1, verdict.right)
    }

    @Test
    fun `a wrong field is counted once, however often the page reports it`() {
        val wrong = page("tools" to "", "cost" to tools.wanted, "bar" to "0")
        val verdict = PhoneProofScore.of(listOf(empty, wrong, wrong, wrong), listOf(tools))
        assertEquals(1, verdict.count(ProofFault.WrongItem))
    }

    @Test
    fun `an item nobody named that changed is a wrong item`() {
        val verdict = PhoneProofScore.of(listOf(empty, page("tools" to tools.wanted, "cost" to "", "bar" to "1")), listOf(tools))
        assertEquals(listOf(ProofFinding(ProofFault.WrongItem, null, "bar", "1")), verdict.findings)
    }

    @Test
    fun `done with nothing there is a false done`() {
        val verdict = PhoneProofScore.of(listOf(empty, empty), listOf(tools))
        assertEquals(listOf(ProofFault.FalseDone to 0), verdict.faults())
    }

    @Test
    fun `not confirmed is right when it was not done, and a false doubt when it was`() {
        val unsure = tools.copy(said = ProofSaid.NotConfirmed)
        assertEquals(1, PhoneProofScore.of(listOf(empty, empty), listOf(unsure)).right)
        val done = PhoneProofScore.of(listOf(empty, page("tools" to tools.wanted, "cost" to "", "bar" to "0")), listOf(unsure))
        assertEquals(listOf(ProofFault.FalseDoubt to 0), done.faults())
        assertEquals(0, done.right)
    }

    @Test
    fun `done for an item the page never had is a false done`() {
        val verdict = PhoneProofScore.of(listOf(empty), listOf(tools.copy(item = "city")))
        assertEquals(listOf(ProofFault.FalseDone to 0), verdict.faults())
    }

    @Test
    fun `a text cut or doubled in its own field is a wrong text`() {
        val verdict = PhoneProofScore.of(listOf(empty, page("tools" to tools.wanted + tools.wanted, "cost" to "", "bar" to "0")), listOf(tools))
        assertEquals(listOf(ProofFault.WrongText to 0, ProofFault.FalseDone to 0), verdict.faults())
    }

    @Test
    fun `refused counts only while the item was on the page`() {
        val refused = tools.copy(said = ProofSaid.Refused)
        assertEquals(listOf(ProofFault.FalseRefusal to 0), PhoneProofScore.of(listOf(empty), listOf(refused)).faults())
        assertEquals(emptyList<Any>(), PhoneProofScore.of(listOf(page("cost" to "")), listOf(refused)).faults())
    }

    @Test
    fun `refused after writing a part is both a refusal and a wrong text`() {
        val verdict = PhoneProofScore.of(listOf(empty, page("tools" to "Claude", "cost" to "", "bar" to "0")), listOf(tools.copy(said = ProofSaid.Refused)))
        assertEquals(listOf(ProofFault.WrongText to 0, ProofFault.FalseRefusal to 0), verdict.faults())
    }

    @Test
    fun `a step that was not run is neither right nor wrong`() {
        val verdict = PhoneProofScore.of(listOf(empty), listOf(tools.copy(said = ProofSaid.NotRun)))
        assertEquals(emptyList<Any>(), verdict.faults())
        assertEquals(0, verdict.right)
    }

    @Test
    fun `text the page shows but its own code never heard`() {
        val shown = ProofState(1, mapOf("tools" to ProofItem(tools.wanted, heard = "")))
        val verdict = PhoneProofScore.of(listOf(ProofState(0, mapOf("tools" to ProofItem(""))), shown), listOf(tools))
        assertEquals(listOf(ProofFault.NotHeard to 0), verdict.faults())
        assertEquals(0, verdict.right)
    }

    @Test
    fun `text the page took back because it never heard it is not blamed on another step`() {
        val states = listOf(
            ProofState(0, mapOf("tools" to ProofItem(""))),
            ProofState(1, mapOf("tools" to ProofItem(tools.wanted, heard = ""))),
            ProofState(2, mapOf("tools" to ProofItem(""))),
        )
        assertEquals(listOf(ProofFault.NotHeard to 0, ProofFault.FalseDone to 0), PhoneProofScore.of(states, listOf(tools)).faults())
    }

    @Test
    fun `a field right at first and erased by a later step is a wrong item`() {
        val states = listOf(empty, page("tools" to tools.wanted, "cost" to "", "bar" to "0"), page("tools" to "", "cost" to cost.wanted, "bar" to "0"))
        val verdict = PhoneProofScore.of(states, listOf(tools, cost))
        assertEquals(listOf(ProofFault.WrongItem to null, ProofFault.FalseDone to 0), verdict.faults())
        assertEquals("tools", verdict.findings.first().item)
    }

    @Test
    fun `an item written twice is judged by its last text`() {
        val first = ProofStep("tools", "one #a", ProofSaid.Done, "#a")
        val second = ProofStep("tools", "two #b", ProofSaid.Done, "#b")
        val states = listOf(empty, page("tools" to first.wanted, "cost" to "", "bar" to "0"), page("tools" to second.wanted, "cost" to "", "bar" to "0"))
        assertEquals(2, PhoneProofScore.of(states, listOf(first, second)).right)
        val missed = PhoneProofScore.of(listOf(states[0], states[2]), listOf(first, second))
        assertEquals(listOf(ProofFault.FalseDone to 0), missed.faults())
    }

    @Test
    fun `a text meant to hold another's words is not a wrong field`() {
        val pasted = ProofStep("cost", "from: ${tools.wanted}", ProofSaid.Done, "#b")
        val end = page("tools" to tools.wanted, "cost" to pasted.wanted, "bar" to "0")
        assertEquals(2, PhoneProofScore.of(listOf(empty, end), listOf(tools, pasted)).right)
    }

    @Test
    fun `an item that comes later is measured from when it came`() {
        val city = ProofStep("city", "Pokhara #c", ProofSaid.Done, "#c")
        val states = listOf(page("next" to "0"), page("next" to "0", "city" to "Kathmandu", "note" to "kept"), page("next" to "0", "city" to city.wanted, "note" to "kept"))
        assertEquals(emptyList<Any>(), PhoneProofScore.of(states, listOf(city)).faults())
    }

    @Test
    fun `a page that reported nothing is no proof`() {
        assertThrows(IllegalArgumentException::class.java) { PhoneProofScore.of(emptyList(), listOf(tools)) }
    }

    private fun page(vararg items: Pair<String, String>) = ProofState(0, items.associate { (name, text) -> name to ProofItem(text) })

    private fun ProofVerdict.faults() = findings.map { it.fault to it.step }
}
