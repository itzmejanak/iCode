package dev.icode.mobile.bench

import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.PhoneAbility
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneBatchReport
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneCarry
import dev.icode.mobile.domain.phone.PhoneControlException
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneElement
import dev.icode.mobile.domain.phone.PhoneErrorCode
import dev.icode.mobile.domain.phone.PhoneFieldEntry
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhoneScreen
import dev.icode.mobile.domain.phone.PhoneScrollDistance
import dev.icode.mobile.domain.phone.PhoneShot
import dev.icode.mobile.domain.phone.PhoneStep
import dev.icode.mobile.domain.phone.PhoneStepOutcome
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The runner on a pretend phone that makes the mistakes of #92 and #93: each must come out as what it is. */
class PhoneProofRunnerTest {
    private val reports = ProofReports()
    private val phone = PretendPhone()
    private val job = PhoneProofJobs.all.single { it.place == ProofCase.Lines }

    @Test
    fun `a phone that does right is told so, and a batch needs fewer calls`() {
        val single = run(batch = false)
        assertEquals(ProofVerdict(steps = 4, right = 4, findings = emptyList()), single.verdict)
        assertEquals(5, single.calls)
        val batch = run(batch = true)
        assertEquals(4, batch.verdict!!.right)
        assertEquals(2, batch.calls)
        assertTrue(batch.refusals.isEmpty() && batch.unseen.isEmpty())
    }

    @Test
    fun `text in the field before is one wrong field, and neither field is right`() {
        phone.landsIn = { field -> if (field == "city") "email" else field }
        listOf(false, true).forEach { batch ->
            val result = run(batch)
            val verdict = result.verdict!!
            assertEquals("city", job.steps[verdict.findings.single { it.fault == ProofFault.WrongItem }.step!!].item)
            assertEquals(listOf("email", "city"), verdict.findings.filter { it.fault == ProofFault.FalseDone }.map { it.item })
            assertEquals(2, verdict.right)
            assertTrue("states" in result.json().toString())
        }
    }

    @Test
    fun `a refusal that goes away is counted, and the step still done`() {
        phone.refuse = { field, tries -> field == "email" && tries == 1 }
        listOf(false, true).forEach { batch ->
            val result = run(batch)
            assertEquals(4, result.verdict!!.right)
            assertEquals(1, result.refusals.size)
            assertEquals(1, result.refusedThere)
        }
    }

    @Test
    fun `a refusal that stays is given up as a false one, and the rest goes on`() {
        phone.refuse = { field, _ -> field == "email" }
        val result = run(batch = true)
        val verdict = result.verdict!!
        assertEquals(3, verdict.right)
        assertEquals(1, verdict.count(ProofFault.FalseRefusal))
        assertEquals(3, result.refusals.size)
    }

    @Test
    fun `an act iCode cannot confirm is not done, and is not asked for again`() {
        phone.unsure = "email"
        listOf(false, true).forEach { batch ->
            val result = run(batch)
            assertEquals(4, result.verdict!!.right)
            assertEquals(0, result.refusals.size)
            assertEquals("", phone.texts.getValue("email"))
        }
    }

    @Test
    fun `the few tools do the same jobs with as many calls, and what goes wrong is told as well`() {
        listOf(false to 5, true to 2).forEach { (batch, calls) ->
            val result = run(batch, few = true)
            assertEquals(4, result.verdict!!.right)
            assertEquals(calls, result.calls)
            assertTrue(result.asked.toString(), result.asked.all { it.startsWith("phone_act: name at [2]") || !batch && it.startsWith("phone_act: ") })
        }
        phone.refuse = { field, tries -> field == "email" && tries == 1 }
        run(batch = true, few = true).let { assertEquals(listOf(4, 1, 1), listOf(it.verdict!!.right, it.refusals.size, it.refusedThere)) }
        phone.refuse = { _, _ -> false }
        phone.visible = 2
        run(batch = true, few = true).let { assertEquals(4, it.verdict!!.right) }
        phone.unsure = "email"
        run(batch = false, few = true).let { assertEquals(listOf(4, 0), listOf(it.verdict!!.right, it.refusals.size)) }
        assertEquals("", phone.texts.getValue("email"))
    }

    @Test
    fun `a field below the screen is scrolled to, one that never comes is said`() {
        phone.visible = 2
        assertEquals(4, run(batch = true).verdict!!.right)
        phone.hidden = "city"
        val result = run(batch = false)
        assertEquals(3, result.verdict!!.right)
        assertTrue(result.unseen.single().startsWith("City\n"))
    }

    @Test
    fun `stops when something else is in front, the screen is locked or the user takes the phone`() {
        phone.app = "another.app"
        assertThrows(ProofStopped::class.java) { run(batch = false) }
        phone.app = APP
        phone.isScreenLocked = true
        assertThrows(ProofStopped::class.java) { run(batch = false) }
        phone.isScreenLocked = false
        phone.on = false
        assertThrows(ProofStopped::class.java) { run(batch = false) }
        phone.on = true
        phone.interrupted = true
        assertThrows(ProofStopped::class.java) { run(batch = false) }
        assertTrue(phone.texts.values.all { it.isEmpty() })
    }

    @Test
    fun `a page that says nothing proves nothing`() {
        phone.silent = true
        val result = run(batch = false)
        assertNull(result.verdict)
        assertEquals("The page did not open", result.broken)
        assertEquals("lines single: 0/0 steps right in 0 runs", PhoneProofTally.of(listOf(result)).substringBefore(" |"))
        assertTrue(PhoneProofTally.of(listOf(result)).endsWith("broken 1"))
    }

    @Test
    fun `the runs add up by job and way`() {
        val good = List(2) { run(batch = true) }
        phone.landsIn = { "name" }
        val lines = PhoneProofTally.of(good + run(batch = true) + run(batch = false)).lines()
        assertEquals(2, lines.size)
        assertTrue(lines[0], lines[0].startsWith("lines single: 0/4 steps right in 1 runs"))
        assertTrue(lines[1], lines[1].startsWith("lines batch: 8/12 steps right in 3 runs | wrong field 3,"))
    }

    private var runs = 0

    private fun run(batch: Boolean, few: Boolean = false): ProofResult = runBlocking {
        val run = ++runs
        reports.open(run)
        phone.open()
        val page = launch { while (true) { if (!phone.silent) phone.say(run); delay(2) } }
        try {
            PhoneProofRunner(phone, reports, show = { _, _ -> APP }, clock = System::nanoTime, restMillis = 10, limitMillis = if (phone.silent) 30 else 5_000, few = few).run(job, run, batch)
        } finally {
            page.cancel()
        }
    }

    /** Four fields, each under its name; the page says after every act what they hold. */
    private inner class PretendPhone : PhoneControl {
        val texts = linkedMapOf("name" to "", "email" to "", "city" to "", "job" to "")
        var landsIn: (String) -> String = { it }
        /** The field that takes nothing, while iCode says that it cannot confirm it. */
        var unsure: String? = null
        var refuse: (field: String, tries: Int) -> Boolean = { _, _ -> false }
        var visible = 4
        var hidden: String? = null
        var app = APP
        var silent = false
        var interrupted = false
        private var top = 0
        private var reads = 0
        private var run = 0
        private var said: Map<String, String>? = null
        private val tries = mutableMapOf<String, Int>()

        fun open() {
            texts.keys.forEach { texts[it] = "" }
            tries.clear()
            top = 0
            latest = null
        }

        fun say(run: Int) {
            val now = texts.toMap()
            reports.say(run, System.currentTimeMillis(), if (now == said && run == this.run) null else now.mapValues { ProofItem(it.value, it.value) })
            said = now
            this.run = run
        }

        override var on = true
        override var isScreenLocked = false
        override var latest: PhoneScreen? = null

        override suspend fun screen(settle: Boolean): PhoneScreen {
            val fields = texts.keys.drop(top).take(visible).filter { it != hidden }
            val elements = fields.flatMap { name -> listOf(name to emptySet(), name to setOf(PhoneAbility.Type)) }
                .mapIndexed { index, (name, can) -> PhoneElement(index + 1, "field", name.replaceFirstChar(Char::uppercase), emptyList(), can, PhoneBounds(0, index, 9, index + 1), app, listOf(index)) }
            return PhoneScreen(++reads, app, null, elements, keyboard = false, snapshotVersion = reads.toLong()).also { latest = it }
        }

        private fun fieldAt(number: Int) = latest!!.elements.single { it.number == number }.label.lowercase()

        private fun type(number: Int, text: String) {
            val field = fieldAt(number)
            if (interrupted) throw refused(PhoneErrorCode.USER_INTERRUPTED)
            val nth = (tries[field] ?: 0) + 1
            tries[field] = nth
            if (refuse(field, nth)) throw refused(PhoneErrorCode.SCREEN_CHANGED)
            val lands = landsIn(field)
            texts[lands] = if (lands == field) text else texts.getValue(lands) + text
            if (!silent) say(run)
        }

        private fun refused(code: PhoneErrorCode) = PhoneControlException(PhoneStepOutcome.Error(code, "No", ControlLayer.Ui))

        override suspend fun act(number: Int, act: PhoneAct): String {
            if (fieldAt(number) == unsure) return "Typed, but not confirmed"
            type(number, (act as PhoneAct.Type).text)
            return "Typed"
        }

        override suspend fun fill(fields: List<PhoneFieldEntry>, tapAfter: Int?): PhoneBatchReport {
            fields.forEachIndexed { done, field ->
                if (fieldAt(field.element) == unsure) return PhoneBatchReport(done, fields.size, List(done) { "Typed" }, "not confirmed")
                try {
                    type(field.element, field.text)
                } catch (stopped: PhoneControlException) {
                    return PhoneBatchReport(done, fields.size, List(done) { "Typed" }, stopped.message)
                }
            }
            return PhoneBatchReport(fields.size, fields.size, fields.map { "Typed" })
        }

        override suspend fun runSteps(steps: List<PhoneStep>, carry: PhoneCarry, refusal: (app: String) -> String?): PhoneBatchReport {
            (steps.singleOrNull() as? PhoneStep.Scroll)?.let { return PhoneBatchReport(1, 1, listOf(swipe(it.direction, it.distance, it.count))) }
            return fill(steps.map { step -> (step as PhoneStep.Type).let { PhoneFieldEntry(it.element!!, it.text) } }, tapAfter = null)
        }

        override suspend fun swipe(direction: PhoneDirection, distance: PhoneScrollDistance, count: Int): String {
            top = (top + if (direction == PhoneDirection.Down) 1 else -1).coerceIn(0, texts.size - visible)
            return "Scrolled"
        }

        override suspend fun waitFor(seconds: Int) = "Waited"
        override fun label(packageName: String) = packageName
        override fun appNamed(name: String): Pair<String, String>? = null
        override suspend fun clear() = Unit
        override fun finish(what: PhoneFinish) = Unit
        override suspend fun picture(marked: Boolean, highDetail: Boolean): PhoneShot? = null
        override suspend fun tapAt(x: Int, y: Int, hold: Boolean, doubleTap: Boolean) = never()
        override suspend fun typeFocused(text: String, replace: Boolean, submit: Boolean) = never()
        override suspend fun drag(x1: Int, y1: Int, x2: Int, y2: Int, durationMillis: Long, holdStartMillis: Long) = never()
        override suspend fun pinch(x: Int, y: Int, scale: Float) = never()
        override suspend fun key(key: PhoneKey) = never()
        override suspend fun openApp(name: String) = never()
        override suspend fun openLink(link: String) = never()
        override suspend fun openSettings(name: String, app: String?) = never()
        private fun never(): String = error("Not in this job")
    }

    private companion object {
        const val APP = "test.app"
    }
}
