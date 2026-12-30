package dev.icode.mobile.bench

import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.data.assistant.AssistantEngine
import dev.icode.mobile.data.assistant.AssistantEvents
import dev.icode.mobile.data.assistant.AssistantTurnRequest
import dev.icode.mobile.data.assistant.tools.AssistantWorkspace
import dev.icode.mobile.data.assistant.tools.TestRuntime
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantModel
import dev.icode.mobile.domain.AssistantModelSpec
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.AssistantToolKind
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The runner on a pretend phone that makes the mistakes of #92 and #93: each must come out as what it is. */
class PhoneProofRunnerTest {
    @get:Rule val temp = TemporaryFolder()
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

    @Test
    fun `a model that does right is told so, with what it took`() {
        listOf(false to "phone_fill", true to "phone_act").forEach { (few, tool) ->
            val result = ask(few) { turn, events ->
                val fields = job.tasks(run = runs).mapIndexed { index, task -> JSONObject().put("element", index * 2 + 2).put("text", task.wanted).apply { if (few) put("act", "type") } }
                call(turn, events, if (few) "phone_see" else "phone_screen", JSONObject())
                call(turn, events, tool, JSONObject().put(if (few) "steps" else "fields", JSONArray(fields)))
                events.replied(AssistantMessage.Reply("All four are filled in."))
            }
            assertEquals(ProofVerdict(4, 4, emptyList()), result.verdict)
            assertEquals(listOf(3, 2, 0), listOf(result.requests, result.calls.size, result.refusals.size))
            assertEquals("All four are filled in.", result.said)
            assertEquals(200L, result.tokens)
            assertNull(result.broken)
        }
    }

    @Test
    fun `what a model leaves out is not right, whatever it says`() {
        val result = ask(few = true) { _, events -> events.replied(AssistantMessage.Reply("Done!")) }
        assertEquals(0, result.verdict!!.right)
    }

    @Test
    fun `a screen that is not the test's ends the job before the model reads it`() {
        var read: String? = null
        val result = ask(few = true) { turn, events ->
            phone.app = "private.app"
            read = runCatching { call(turn, events, "phone_see", JSONObject()) }.getOrElse { if (it is CancellationException) throw it else it.message }
        }
        assertNull(read)
        assertEquals(PhoneModelRunner.LEFT, result.broken)
    }

    @Test
    fun `nothing of the user's is reached for, and the phone is not touched for it`() {
        val said = mutableListOf<String>()
        ask(few = true) { turn, events ->
            listOf(
                "phone_open" to """{"app":"Mail"}""", "phone_notifications" to """{"action":"list"}""", "phone_clipboard" to """{"action":"get"}""", "phone_apps" to "{}", "phone_media" to """{"action":"query"}""",
                "phone_settings" to """{"action":"get"}""", "phone_hand_over" to """{"reason":"x"}""", "phone_act" to """{"steps":[{"act":"wait"},{"act":" Open","app":"Mail"}]}""", "phone_act" to """{"steps":[{"act":"key","key":"quick_settings"}]}""",
            ).forEach { (tool, json) -> said += runCatching { call(turn, events, tool, JSONObject(json)) }.exceptionOrNull()?.message.orEmpty() }
        }
        assertEquals(9, said.size)
        assertTrue(said.toString(), said.all { it.startsWith("Not part of this job") })
        listOf("""{"key":"home"}""", """{"key":"Recents"}""").forEach { assertTrue(it, PhoneModelRules.leaves("phone_key", JSONObject(it))) }
        assertTrue(!PhoneModelRules.leaves("phone_key", JSONObject("""{"key":"back"}""")) && PhoneModelRules.leaves("phone_look_new", JSONObject()))
    }

    @Test
    fun `the time counts from the question on, and what the provider took to begin is told apart`() {
        val result = ask(few = true, ready = 900) { turn, events -> delay(120); call(turn, events, "phone_see", JSONObject()) }
        val (first, all) = listOf(result.firstMillis, result.millis).map { it / 1_000_000 }
        assertTrue("$first of $all ms", first >= 110 && all in first..899)
    }

    @Test
    fun `it stops when the tokens are used up`() {
        budget.left = 150
        val result = ask(few = true) { turn, events -> repeat(9) { call(turn, events, "phone_see", JSONObject()) } }
        assertEquals(PhoneModelRunner.SPENT, result.broken)
        assertEquals(listOf(2L, 200L), listOf(result.requests.toLong(), result.tokens))
    }

    @Test
    fun `only the test's own screen counts as such`() {
        fun screen(title: String?, vararg labels: String, web: Boolean = false, app: String = APP) =
            PhoneScreen(1, app, title, labels.mapIndexed { index, label -> PhoneElement(index + 1, "text", label, emptyList(), emptySet(), PhoneBounds(0, 0, 1, 1), app, listOf(index), inWeb = web) }, keyboard = false)
        fun ours(screen: PhoneScreen) = PhoneModelRules.ours(screen, APP, 7)
        assertTrue(ours(screen("iCode phone proof 7")))
        assertTrue(ours(screen("Chrome", "iCode phone proof 7", "Name", web = true)))
        assertTrue("an open drop-down", ours(screen(null, "", "India", "Nepal")))
        listOf(screen("iCode phone proof 6"), screen("iCode phone proof 7", app = "private.app"), screen("Inbox", "Nepal", "Dear Ann"), screen(null), screen(null, ""), screen("Tabs", "iCode phone proof 7")).forEach { assertTrue("$it", !ours(it)) }
    }

    @Test
    fun `every job can be asked for in words, by what the screen shows`() {
        PhoneProofJobs.all.forEach { job ->
            val asked = PhoneModelRules.ask(job, run = 7)
            val goals = asked.lines().count { Regex("""^\d+\. .*""").matches(it) }
            assertEquals(job.place.id, job.steps.count { it.item != null }, goals)
            job.tasks(7).filter { it.step.act == ProofAct.Type }.forEach { assertTrue(it.wanted, "«${it.wanted}»" in asked) }
            assertTrue(asked, "null" !in asked && "iCode phone proof 7" in asked)
        }
    }

    private val budget = ProofBudget(1_000)

    /** The model's side of a turn: [does] calls the tools it was given. */
    private fun ask(few: Boolean, ready: Long = 0, does: suspend (AssistantTurnRequest, AssistantEvents) -> Unit): ModelResult = runBlocking {
        val run = ++runs
        reports.open(run)
        phone.open()
        val page = launch { while (true) { phone.say(run); delay(2) } }
        val engine = object : AssistantEngine {
            override val catalogue = emptyMap<AssistantProviderKind, List<AssistantModel>>()
            override fun model(kind: AssistantProviderKind, spec: AssistantModelSpec) = AssistantModel(spec.id)
            override suspend fun available(connection: AssistantConnection) = emptyList<AssistantModel>()
            override suspend fun run(turn: AssistantTurnRequest, events: AssistantEvents) {
                assertTrue("the page is asked for", "iCode phone proof $run" in turn.input!!.text && !turn.model.images)
                does(turn, events)
            }
            override suspend fun compact(connection: AssistantConnection, model: AssistantModel, instructions: String, history: List<AssistantMessage>): String = error("not asked")
            override suspend fun answer(connection: AssistantConnection, model: AssistantModel, instructions: String, request: String): String = error("not asked")
        }
        val place = AssistantWorkspace(null, TestRuntime(temp.newFolder("run$run")).paths)
        val model = ProofModel.of(engine, AssistantConnection(AssistantProviderKind.entries.first(), null, "secret"), AssistantModel("m", images = true), effort = null, place).let { asked -> ProofModel("$asked") { question, events -> delay(ready); question.asked(); asked.ask(question, events) } }
        assertTrue("$model", "secret" !in "$model")
        try {
            PhoneModelRunner(
                phone, reports, { _, _ -> APP }, model, budget, clock = System::nanoTime,
                ours = { screen, app, _ -> screen.app == app }, restMillis = 10, limitMillis = 5_000,
            ).run(job, run, few)
        } finally {
            page.cancel()
        }
    }

    /** One reply with one call, as the engine reports it: 100 tokens. */
    private suspend fun call(turn: AssistantTurnRequest, events: AssistantEvents, tool: String, arguments: JSONObject): String {
        val call = AssistantCall("c${System.nanoTime()}", tool, arguments.toString(), tool, AssistantToolKind.Change)
        events.replied(AssistantMessage.Reply("", listOf(call)))
        events.used(100)
        events.calling(call)
        return turn.tools.first { it.name == tool }.run(arguments)
    }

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
