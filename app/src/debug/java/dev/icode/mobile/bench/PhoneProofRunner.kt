package dev.icode.mobile.bench

import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.assistant.tools.PhoneToolSet
import dev.icode.mobile.data.assistant.tools.PhoneTools
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.phone.PhoneErrorCode
import dev.icode.mobile.domain.phone.PhoneReading
import dev.icode.mobile.domain.phone.PhoneScreen
import org.json.JSONArray
import org.json.JSONObject

/** The runs end: the phone is not on the test page any more, so nothing more may be tapped or typed. */
internal class ProofStopped(message: String) : Exception(message)

/** One job done once. [broken] says why it proves nothing: then there is no [verdict]. */
internal data class ProofResult(
    val job: ProofCase,
    val batch: Boolean,
    val run: Int,
    val calls: Int = 0,
    val millis: Long = 0L,
    val verdict: ProofVerdict? = null,
    /** What iCode said each time it refused, the tries that worked later included. */
    val refusals: List<String> = emptyList(),
    /** Those of them for an item the page did have then. */
    val refusedThere: Int = 0,
    /** Steps whose element was never seen, with the first screen it was missed on. */
    val unseen: List<String> = emptyList(),
    val broken: String? = null,
    val states: List<ProofState> = emptyList(),
    /** Each act that was asked for: the item, the element chosen for it and where that was, so the choice itself can be checked. */
    val asked: List<String> = emptyList(),
) {
    /** For the file: a run that went wrong with what its page reported, a good one without. */
    fun json(): JSONObject = JSONObject()
        .put("job", job.id).put("batch", batch).put("run", run).put("calls", calls).put("millis", millis)
        .put("steps", verdict?.steps ?: 0).put("right", verdict?.right ?: 0)
        .put("faults", JSONArray(verdict?.findings.orEmpty().map { JSONObject().put("fault", it.fault.name).put("step", it.step ?: JSONObject.NULL).put("item", it.item).put("saw", it.saw) }))
        .put("refusals", JSONArray(refusals)).put("refusedThere", refusedThere).put("unseen", JSONArray(unseen)).put("asked", JSONArray(asked)).put("broken", broken ?: JSONObject.NULL)
        .apply {
            if (verdict?.findings.isNullOrEmpty() && broken == null) return@apply
            put("states", JSONArray(states.map { state -> JSONObject().put("at", state.at).put("items", JSONObject(state.items.mapValues { (_, item) -> JSONArray(listOf(item.shown, item.heard)) })) }))
        }
}

/**
 * Does a [ProofJob] on the phone through iCode's own phone tools, as a model would call them, and has the
 * page's report judged (docs/phone-control-steps.md, 2.2). It goes by the tools alone, so the same runs
 * measure the way iCode works the phone before it is changed and after.
 */
internal class PhoneProofRunner(
    private val phone: PhoneControl,
    private val reports: ProofReports,
    /** Opens a case for a run; the package that then is in front. */
    private val show: suspend (ProofCase, Int) -> String,
    private val clock: () -> Long,
    /** The clock the pages report by. */
    private val pageClock: () -> Long = System::currentTimeMillis,
    /** How long the page is watched after the last act: text that comes late still counts. */
    private val restMillis: Long = 700L,
    private val limitMillis: Long = 10_000L,
    /** With the few tools of 5.6, not the 24. */
    private val few: Boolean = false,
) {
    suspend fun run(job: ProofJob, run: Int, batch: Boolean): ProofResult {
        val app = show(job.place, run)
        val nothing = ProofResult(job.place, batch, run)
        reports.after(run, at = 0, limitMillis) ?: return nothing.copy(broken = "The page did not open")
        return Turn(job.tasks(run), job.headings, app, run, batch).work(nothing)
    }

    /** One job as one turn of a model: its calls, and what it has seen so far. */
    private inner class Turn(private val tasks: List<ProofTask>, private val headings: Set<String>, private val app: String, private val run: Int, private val batch: Boolean) {
        private val tools: Map<String, AssistantTool> =
            (if (few) PhoneToolSet(phone, AssistantStep()).all(includeVision = false) else PhoneTools(phone, AssistantStep()).all(includeVision = false)).associateBy { it.name }
        private val left = ArrayDeque(tasks.indices.toList())
        private val said = Array(tasks.size) { ProofSaid.NotRun }
        private val refusals = mutableListOf<String>()
        private val unseen = mutableListOf<String>()
        private val asked = mutableListOf<String>()
        private var refusedThere = 0
        private var calls = 0
        private var millis = 0L
        private var tries = 0
        private var looks = 0

        suspend fun work(nothing: ProofResult): ProofResult {
            ask("phone_screen", JSONObject())
            while (left.isNotEmpty() && calls < MAX_CALLS) {
                val screen = screen()
                val call = PhoneProofJobs.plan(screen, app, left.map(tasks::get), headings, batch)
                if (call == null) look(screen) else act(if (few) call.few() else call)
            }
            val end = reports.after(run, pageClock() + restMillis, limitMillis)
            val broken = when {
                end == null -> "The page stopped reporting"
                end.error != null -> "The page broke: ${end.error}"
                end.states.isEmpty() -> "The page reported nothing"
                else -> null
            }
            val steps = tasks.withIndex().mapNotNull { (index, task) -> task.step.item?.let { ProofStep(it, task.wanted, said[index], task.mark) } }
            return nothing.copy(
                calls = calls, millis = millis, verdict = if (broken == null) PhoneProofScore.of(end!!.states, steps) else null,
                refusals = refusals, refusedThere = refusedThere, unseen = unseen, broken = broken, states = reports.of(run).states, asked = asked,
            )
        }

        private suspend fun act(call: ProofCall) {
            looks = 0
            asked += call.told
            val answer = ask(call.tool, call.arguments)
            val unsure = UNSURE in answer.text
            val refusal = answer.text.takeIf { answer.refused }
            if (unsure && refusal == null) { said[left.removeFirst()] = ProofSaid.NotConfirmed; return }
            val done = if (refusal == null) call.covers else COMPLETED.find(refusal)?.groupValues?.get(1)?.toInt()?.coerceAtMost(call.covers) ?: 0
            repeat(done) { said[left.removeFirst()] = ProofSaid.Done }
            if (done > 0) tries = 0
            if (refusal == null) return
            if (refusal.startsWith("[${PhoneErrorCode.USER_INTERRUPTED.wire}]")) throw ProofStopped("The user took the phone")
            // Not a refusal: it was tried, and iCode says that it cannot tell what became of it.
            if (unsure) { left.removeFirstOrNull()?.let { said[it] = ProofSaid.NotConfirmed }; return }
            refusals += refusal.lineSequence().first()
            val next = left.firstOrNull() ?: return
            if (tasks[next].step.item in reports.of(run).states.lastOrNull()?.items.orEmpty()) refusedThere++
            if (++tries < MAX_TRIES) return
            said[left.removeFirst()] = ProofSaid.Refused
            tries = 0
        }

        /** The next step's element is not on [screen]: waits after a tap, scrolls down and back up, then goes on without it. */
        private suspend fun look(screen: PhoneScreen) {
            val next = left.first()
            val tapped = next == 0 || tasks[next - 1].step.act == ProofAct.Tap
            val ways = if (tapped) listOf(WAIT) + SCROLLS else SCROLLS + WAIT
            if (looks == 0) missed = screen
            val way = ways.getOrNull(looks++)
            if (way == null) {
                unseen += "${tasks[next].step.under ?: tasks[next].step.labels.first()}\n${missed?.let(PhoneReading::text)}"
                left.removeFirst()
                looks = 0
            } else if (way == WAIT) {
                ask("phone_wait", JSONObject().put("seconds", 1))
            } else {
                ask("phone_scroll", JSONObject().put("direction", way))
            }
        }

        private var missed: PhoneScreen? = null

        /** The screen the model has. Anything else in front — the user took the phone, a call came — ends the runs. */
        private suspend fun screen(): PhoneScreen {
            if (!phone.on) throw ProofStopped("Phone control is off")
            if (phone.latest?.app != app) ask("phone_screen", JSONObject())
            if (phone.isScreenLocked) throw ProofStopped("The screen is locked")
            return phone.latest?.takeIf { it.app == app } ?: throw ProofStopped("${phone.latest?.app ?: "Nothing"} is in front, not $app")
        }

        /** Calls a tool, and gives what it answered. */
        private suspend fun ask(name: String, given: JSONObject): Answer {
            val call = ProofCall(name, given, covers = 0, told = name).let { if (few && name !in tools) it.few() else it }
            val (tool, arguments) = call.tool to call.arguments
            calls++
            val began = clock()
            return try {
                Answer(tools.getValue(tool).run(arguments), refused = false)
            } catch (refused: AssistantToolException) {
                Answer(refused.message.orEmpty(), refused = true)
            } finally {
                millis += clock() - began
            }
        }
    }

    private class Answer(val text: String, val refused: Boolean)

    private companion object {
        const val MAX_CALLS = 60

        /** How iCode says that it cannot tell whether an act arrived. */
        const val UNSURE = "not confirmed"

        /** A model tries again a time or two, then gives up. */
        const val MAX_TRIES = 3
        const val WAIT = "wait"
        val SCROLLS = List(5) { "down" } + List(6) { "up" }
        val COMPLETED = Regex("""^Completed (\d+)/""")
    }
}

/** The runs added up, a line for each job, one by one and as a batch. */
internal object PhoneProofTally {
    fun of(results: List<ProofResult>): String = results.groupBy { it.job to it.batch }.toList()
        .sortedWith(compareBy({ it.first.first }, { it.first.second }))
        .joinToString("\n") { (key, runs) -> line(key.first, key.second, runs) }

    private fun line(job: ProofCase, batch: Boolean, runs: List<ProofResult>): String {
        val good = runs.filter { it.verdict != null }
        fun faults(fault: ProofFault) = good.sumOf { it.verdict!!.count(fault) }
        return "${job.id} ${if (batch) "batch" else "single"}: ${good.sumOf { it.verdict!!.right }}/${good.sumOf { it.verdict!!.steps }} steps right in ${good.size} runs" +
            " | wrong field ${faults(ProofFault.WrongItem)}, wrong text ${faults(ProofFault.WrongText)}, not heard ${faults(ProofFault.NotHeard)}, false done ${faults(ProofFault.FalseDone)}, false doubt ${faults(ProofFault.FalseDoubt)}" +
            " | refused ${good.sumOf { it.refusals.size }}, of them there ${good.sumOf { it.refusedThere }}, given up ${faults(ProofFault.FalseRefusal)}, unseen ${good.sumOf { it.unseen.size }}" +
            " | calls ${middle(good.map { it.calls.toLong() })}, ms ${middle(good.map { it.millis })}, broken ${runs.size - good.size}"
    }

    /** The middle one of [values]: one slow run does not move it. */
    private fun middle(values: List<Long>): Long = values.sorted().let { it.getOrElse(it.size / 2) { 0L } }
}
