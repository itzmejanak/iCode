package dev.icode.mobile.bench

import dev.icode.mobile.domain.phone.PhoneAbility
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneElement
import dev.icode.mobile.domain.phone.PhoneScreen
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The proof runs' jobs: a wrong field must always be iCode's doing, never the runner's own choice. */
class PhoneProofJobsTest {
    @Test
    fun `every word of a text tells its step and its run`() {
        val words = PhoneProofJobs.all.flatMap { job ->
            listOf(1, 11).flatMap { run ->
                job.tasks(run).filter { it.step.act == ProofAct.Type }.onEach { task ->
                    assertTrue(task.text, task.text.split(' ', '\n').all { task.mark in it })
                }.map { it.mark }
            }.also { marks -> marks.forEach { mark -> assertEquals(mark, 1, marks.count { mark in it }) } }
        }
        assertTrue(words.isNotEmpty())
        assertEquals("asha-3b@example.com", job(ProofCase.Lines).tasks(3)[1].wanted)
    }

    @Test
    fun `each web job names items its own page has, and leaves out only the bar`() {
        val html = File("src/debug/assets/phone-proof.html").readText()
        PhoneProofJobs.all.filterNot { it.place.native }.forEach { job ->
            val section = html.substringAfter("<section data-case=\"${job.place.id}\">").substringBefore("</section>")
            val items = Regex("""data-item="([^"]+)"""").findAll(section).map { it.groupValues[1] }.toSet()
            assertEquals(job.place.id, items - "bar", job.steps.mapNotNull { it.item }.toSet())
        }
        assertEquals(ProofCase.entries, PhoneProofJobs.all.map { it.place })
    }

    @Test
    fun `fields of one name are told apart by the words above them`() {
        val screen = screen(words("The best part"), field("Your answer"), words("The worst part"), field("Your answer"))
        val steps = job(ProofCase.Mixed).steps.filter { it.under != null }
        assertEquals(listOf(2, 4), steps.map { find(screen, it, ProofCase.Mixed) })
    }

    @Test
    fun `a field that is not on the screen is not taken for the next one`() {
        val hidden = screen(words("The best part"), words("The worst part"), field("Your answer"))
        val best = job(ProofCase.Mixed).steps.first { it.under == "The best part" }
        assertNull(find(hidden, best, ProofCase.Mixed))
        val cut = screen(field("Your answer"), words("The worst part"), field("Your answer"))
        assertNull(find(cut, best, ProofCase.Mixed))
    }

    @Test
    fun `a field whose page is not all there yet is not looked for in the browser's own bar`() {
        val job = job(ProofCase.Lines)
        val step = job.steps.single { it.item == "job" }
        val page = PhoneElement(1, "text", "Job", emptyList(), emptySet(), PhoneBounds(0, 0, 100, 9), APP, listOf(0, 0), inWeb = true)
        val bar = PhoneElement(2, "field", "Search or type URL", emptyList(), setOf(PhoneAbility.Type), PhoneBounds(0, 10, 100, 19), APP, listOf(0, 1))
        val field = bar.copy(label = "Job", inWeb = true)
        fun screen(vararg elements: PhoneElement) = PhoneScreen(1, APP, null, elements.toList(), keyboard = false)
        assertNull(PhoneProofJobs.find(screen(page, bar), APP, step, job.headings))
        assertEquals(field, PhoneProofJobs.find(screen(page, field), APP, step, job.headings))
    }

    @Test
    fun `a person's button is the one beside their name`() {
        val (third, fifth, last) = job(ProofCase.People).steps
        val screen = screen(words("Person 20"), button("Follow"), words("Person 3"), button("Following"), words("Person 4"), button("Follow"), words("Person 5"), button("Follow"))
        assertNull(find(screen, third, ProofCase.People))
        assertEquals(8, find(screen, fifth, ProofCase.People))
        assertEquals(2, find(screen, last, ProofCase.People))
        assertNull(find(screen(words("Person 30"), button("Follow")), third, ProofCase.People))
    }

    @Test
    fun `an element of another app is never meant`() {
        val screen = screen(button("Save"))
        assertNull(PhoneProofJobs.find(screen, "another.app", job(ProofCase.Form).steps.last()))
    }

    @Test
    fun `one act a call, or as many as the screen shows`() {
        val lines = job(ProofCase.Lines)
        val tasks = lines.tasks(1)
        val screen = screen(words("Name"), field("Name"), words("Email"), field("Email"), words("City"), field("City"))
        val single = PhoneProofJobs.plan(screen, APP, tasks, lines.headings, batch = false)!!
        assertEquals("phone_type" to 1, single.tool to single.covers)
        assertEquals("""{"element":2,"text":"Asha-1a Rai-1a"}""", ordered(single, "element", "text"))
        val batch = PhoneProofJobs.plan(screen, APP, tasks, lines.headings, batch = true)!!
        assertEquals("phone_fill" to 3, batch.tool to batch.covers)
        assertEquals(listOf(2, 4, 6), batch.arguments.getJSONArray("fields").let { all -> List(all.length()) { all.getJSONObject(it).getInt("element") } })
        assertNull(PhoneProofJobs.plan(screen, APP, tasks.drop(3), lines.headings, batch = true))
    }

    @Test
    fun `text and choices go together, and a list is opened before its option is looked for`() {
        val mixed = job(ProofCase.Mixed)
        val screen = screen(words("Your role"), field("Your role"), button("Daily"), button("Weekly"), words("The best part"), field("Your answer"))
        val call = PhoneProofJobs.plan(screen, APP, mixed.tasks(1), mixed.headings, batch = true)!!
        assertEquals("phone_actions" to 3, call.tool to call.covers)
        assertEquals(listOf("type 2", "tap 4", "type 6"), call.arguments.getJSONArray("steps").let { all -> List(all.length()) { i -> all.getJSONObject(i).let { "${it.getString("act")} ${it.getInt("element")}" } } })
        val choices = job(ProofCase.Choices)
        val open = PhoneProofJobs.plan(screen(button("Country Choose"), button("Plan Free"), button("Save")), APP, choices.tasks(1), choices.headings, batch = true)!!
        assertEquals("phone_tap" to 1, open.tool to open.covers)
    }

    @Test
    fun `a text that goes over a selection is typed alone, and the field should hold what is around it too`() {
        val over = job(ProofCase.Selected)
        val task = over.tasks(1)[1]
        assertEquals("over-1b it-1b" to "Keep over-1b it-1b end", task.text to task.wanted)
        val screen = screen(words("Title"), field("Title"), button("Pick in title"))
        val call = PhoneProofJobs.plan(screen, APP, over.tasks(1), over.headings, batch = true)!!
        val steps = call.arguments.getJSONArray("steps")
        assertEquals("tap 3", steps.getJSONObject(0).let { "${it.getString("act")} ${it.getInt("element")}" })
        assertEquals("over-1b it-1b" to false, steps.getJSONObject(1).let { it.getString("text") to it.getBoolean("replace") })
        val alone = PhoneProofJobs.plan(screen, APP, over.tasks(1).drop(1), over.headings, batch = false)!!
        assertEquals("over-1b it-1b" to false, alone.arguments.let { it.getString("text") to it.getBoolean("replace") })
    }

    @Test
    fun `the computer chooses the jobs, the way and the runs`() {
        assertEquals(PhoneProofJobs.all.size * 2, ProofOrder.of(null, null, 1).size)
        val some = ProofOrder.of("growing, form", "batch", 2)
        assertEquals(listOf("growing", "form", "growing", "form"), some.map { it.job.place.id })
        assertTrue(some.all { it.batch })
        assertThrows(IllegalArgumentException::class.java) { ProofOrder.of("nothing", null, 1) }
        assertThrows(IllegalArgumentException::class.java) { ProofOrder.of(null, "fast", 1) }
        assertThrows(IllegalArgumentException::class.java) { ProofOrder.of(null, null, 0) }
    }

    private fun job(place: ProofCase) = PhoneProofJobs.all.single { it.place == place }

    private fun find(screen: PhoneScreen, step: ProofDo, place: ProofCase) = PhoneProofJobs.find(screen, APP, step, job(place).headings)?.number

    private fun ordered(call: ProofCall, vararg names: String) = names.joinToString(",", "{", "}") { name ->
        "\"$name\":" + call.arguments.get(name).let { if (it is String) "\"$it\"" else it }
    }

    private fun words(text: String) = text to emptySet<PhoneAbility>()
    private fun field(label: String) = label to setOf(PhoneAbility.Type, PhoneAbility.Tap)
    private fun button(label: String) = label to setOf(PhoneAbility.Tap)

    private fun screen(vararg all: Pair<String, Set<PhoneAbility>>) = PhoneScreen(
        id = 1, app = APP, title = null, keyboard = false,
        elements = all.mapIndexed { index, (label, can) -> PhoneElement(index + 1, "text", label, emptyList(), can, PhoneBounds(0, index * 10, 100, index * 10 + 9), APP, listOf(0, index)) },
    )

    private companion object {
        const val APP = "test.app"
    }
}
