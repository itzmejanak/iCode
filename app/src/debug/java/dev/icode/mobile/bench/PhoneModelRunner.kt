package dev.icode.mobile.bench

import dev.icode.mobile.data.assistant.AssistantAllowed
import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.data.assistant.AssistantEngine
import dev.icode.mobile.data.assistant.AssistantEvents
import dev.icode.mobile.data.assistant.AssistantInstructions
import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.assistant.AssistantTurnException
import dev.icode.mobile.data.assistant.AssistantTurnRequest
import dev.icode.mobile.data.assistant.tools.AssistantWorkspace
import dev.icode.mobile.data.assistant.tools.PhoneToolSet
import dev.icode.mobile.data.assistant.tools.PhoneTools
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantEffort
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.AssistantModel
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantPermissions
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.phone.PhoneScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** What a model is asked in one job: the words, and the tools it has for it. [asked] is called as it goes out: what comes before is no part of the job. */
internal class ProofQuestion(val text: String, val few: Boolean, val tools: List<AssistantTool>, val step: AssistantStep, val maxRequests: Int, val asked: () -> Unit = {})

/** The model the runs ask, the one the user has set up: [ask] has it answer. Its [name] never holds a key. */
internal class ProofModel(private val name: String, val ask: suspend (ProofQuestion, AssistantEvents) -> Unit) {
    override fun toString(): String = name

    companion object {
        /** The assistant's own [model], asked as it is in a chat in [place]. */
        fun of(engine: AssistantEngine, connection: AssistantConnection, model: AssistantModel, effort: AssistantEffort?, place: AssistantWorkspace) =
            ProofModel("${connection.kind} · ${model.id} · effort ${effort ?: "its own"}") { question, events ->
                val instructions = AssistantInstructions.of(place, AssistantMode.Code, AssistantPermission.FullAccess, null, phoneTools = true, seesPictures = false, fewPhoneTools = question.few)
                engine.run(AssistantTurnRequest(connection, model.copy(images = false), effort, instructions, emptyList(), AssistantMessage.User(question.text), question.tools, question.maxRequests), events)
            }
    }
}

/** How many tokens the runs may still read and write, all together. */
internal class ProofBudget(@Volatile var left: Long)

/** One job asked of a model once, with the few tools or the old ones. */
internal data class ModelResult(
    val job: ProofCase,
    val few: Boolean,
    val run: Int,
    val requests: Int,
    /** What it did, call by call. */
    val calls: List<String>,
    val refusals: List<String>,
    val tokens: Long,
    /** From the question to the last word of the answer, and the part of it that iCode took. */
    val millis: Long,
    val phoneMillis: Long,
    /** Until the first thing it did: what the provider took to begin. */
    val firstMillis: Long,
    /** Each time the provider had to be asked again. */
    val retries: List<String>,
    val verdict: ProofVerdict?,
    val said: String,
    val broken: String?,
) {
    fun json(): JSONObject = JSONObject().put("job", job.id).put("tools", if (few) "few" else "old").put("run", run).put("requests", requests).put("calls", JSONArray(calls))
        .put("refusals", JSONArray(refusals)).put("tokens", tokens).put("millis", millis).put("phoneMillis", phoneMillis).put("firstMillis", firstMillis).put("retries", JSONArray(retries)).put("steps", verdict?.steps ?: 0).put("right", verdict?.right ?: 0)
        .put("faults", JSONArray(verdict?.findings.orEmpty().map { JSONObject().put("fault", it.fault.name).put("item", it.item).put("saw", it.saw) }))
        .put("said", said).put("broken", broken ?: JSONObject.NULL)

    override fun toString(): String = "${job.id} ${if (few) "few" else "old"}: ${verdict?.right ?: 0}/${verdict?.steps ?: 0} right, $requests requests, ${calls.size} calls, ${refusals.size} refused, $tokens tokens, $millis ms (iCode $phoneMillis, first answer after $firstMillis)${if (retries.isEmpty()) "" else ", ${retries.size} retries"}${broken?.let { ", $it" }.orEmpty()}"
}

/**
 * Has a real model do a [ProofJob] with iCode's phone tools (docs/phone-control-steps.md, 5.7), and the page's
 * report judged. It gets the phone tools and nothing else, is told only of the test screens, and is stopped
 * before it reads any other: a screen of the user's never goes to it.
 */
internal class PhoneModelRunner(
    private val phone: PhoneControl,
    private val reports: ProofReports,
    private val show: suspend (ProofCase, Int) -> String,
    private val asked: ProofModel,
    private val budget: ProofBudget,
    private val clock: () -> Long,
    private val pageClock: () -> Long = System::currentTimeMillis,
    private val ours: (PhoneScreen, app: String, run: Int) -> Boolean = PhoneModelRules::ours,
    private val restMillis: Long = 700L,
    private val limitMillis: Long = 10_000L,
) {
    suspend fun run(job: ProofJob, run: Int, few: Boolean): ModelResult {
        if (!phone.on) throw ProofStopped("Phone control is off")
        val app = show(job.place, run)
        val turn = Turn(job, app, run, few)
        reports.after(run, at = 0, limitMillis) ?: return turn.result(null, 0, "The page did not open")
        return turn.work()
    }

    private inner class Turn(private val job: ProofJob, private val app: String, private val run: Int, private val few: Boolean) : AssistantEvents {
        private val step = AssistantStep(progress = { if ("etrying" in it) retries += it })
        private val retries = mutableListOf<String>()
        private var began = 0L
        private var first = 0L
        private var requests = 0
        private val calls = mutableListOf<String>()
        private val refusals = mutableListOf<String>()
        private var tokens = 0L
        private var phoneMillis = 0L
        private var said = ""

        /** Why it was ended from here. */
        private var ended: String? = null

        suspend fun work(): ModelResult {
            // Without pictures: what slides over the page, a message of the user's, would be in them.
            val tools = (if (few) PhoneToolSet(phone, step).all(includeVision = false) else PhoneTools(phone, step).all(includeVision = false)).map(::OnPage)
            val question = ProofQuestion(PhoneModelRules.ask(job, run), few, tools, step, MAX_REQUESTS, asked = { began = clock() })
            began = clock()
            var broken: String? = null
            try {
                withTimeoutOrNull(LONGEST_MILLIS) { asked.ask(question, this@Turn); true } ?: run { broken = "Its time was up" }
            } catch (stopped: CancellationException) {
                broken = ended ?: throw stopped
            } catch (failed: AssistantTurnException) {
                broken = failed.message
            }
            val millis = clock() - began
            val end = reports.after(run, pageClock() + restMillis, limitMillis)
            val verdict = end?.takeIf { it.error == null && it.states.isNotEmpty() }?.let { report ->
                PhoneProofScore.of(report.states, job.tasks(run).mapNotNull { task -> task.step.item?.let { ProofStep(it, task.wanted, ProofSaid.Done, task.mark) } })
            }
            return result(verdict, millis, broken ?: "The page stopped reporting".takeIf { verdict == null })
        }

        fun result(verdict: ProofVerdict?, millis: Long, broken: String?) = ModelResult(job.place, few, run, requests, calls, refusals, tokens, millis, phoneMillis, first, retries, verdict, said, broken)

        private fun begun() { if (first == 0L) first = clock() - began }

        private fun end(why: String): Nothing { ended = why; throw CancellationException(why) }

        override fun writing(reasoning: String, text: String) = Unit
        override fun replied(reply: AssistantMessage.Reply) { begun(); requests++; step.calls = reply.calls; if (reply.text.isNotBlank()) said = reply.text }
        override fun calling(call: AssistantCall) { begun(); step.current = call; calls += "${call.tool}: ${call.summary}" }
        override fun answered(result: AssistantResult) { if (result.failed) refusals += "${result.tool}: ${result.output.lineSequence().first()}" }
        override fun used(tokens: Long) {
            this.tokens += tokens
            budget.left -= tokens
            if (budget.left <= 0) end(SPENT)
        }

        /** A tool that works on the test screen alone. */
        private inner class OnPage(private val tool: AssistantTool) : AssistantTool by tool {
            override val reading: AssistantTool? get() = null

            override suspend fun run(arguments: JSONObject): String {
                if (PhoneModelRules.leaves(tool.name, arguments)) throw AssistantToolException("Not part of this job: all of it is on the screen in front")
                val began = clock()
                val answer = runCatching { withContext(AssistantAllowed { it.root == AssistantPermissions.appRoot(app) }) { tool.run(arguments) } }
                phoneMillis += clock() - began
                // Its answer holds the screen that was read last, also when it is a refusal.
                phone.latest?.let { if (!ours(it, app, run)) end(LEFT) }
                return answer.getOrThrow()
            }
        }
    }

    internal companion object {
        const val LEFT = "Something else came in front: it was not shown to the model"
        const val SPENT = "The tokens for these runs are used up"
        private const val MAX_REQUESTS = 30
        private const val LONGEST_MILLIS = 240_000L
    }
}

internal object PhoneModelRules {
    private val STAYS = setOf(
        "phone_see", "phone_act", "phone_screen", "phone_wait", "phone_tap", "phone_type", "phone_fill", "phone_actions", "phone_scroll", "phone_drag", "phone_pinch", "phone_key", "phone_done",
    )
    private val LEAVES = setOf("home", "recents", "notifications", "quick settings")

    /** True for a call that would go to another app, or to anything of the user's. */
    fun leaves(tool: String, arguments: JSONObject): Boolean {
        val steps = arguments.optJSONArray("steps").let { steps -> (0 until (steps?.length() ?: 0)).mapNotNull { steps?.optJSONObject(it) } }
        return tool !in STAYS || (steps + arguments).any { it.optString("act").trim().equals("open", ignoreCase = true) || it.optString("key").trim().lowercase().replace('_', ' ') in LEAVES }
    }

    /** True for the test screen of [run], and for the list that Chrome lays over it when one of its drop-downs is open. */
    fun ours(screen: PhoneScreen, app: String, run: Int): Boolean {
        if (screen.app != app) return false
        val name = "${PhoneProofReceiver.TITLE} $run"
        if (screen.title == name || screen.elements.any { it.inWeb && it.label == name }) return true
        val said = screen.elements.map { it.label }.filter { it.isNotBlank() }
        return said.isNotEmpty() && said.all { it in OPTIONS }
    }

    private val OPTIONS = setOf("Choose", "India", "Nepal", "Norway", "Small", "Medium", "Large")

    /** [job] as a person would ask for it. */
    fun ask(job: ProofJob, run: Int): String {
        val goals = job.tasks(run).mapNotNull { task ->
            val step = task.step
            val item = step.item ?: return@mapNotNull null
            if (step.act == ProofAct.Type) return@mapNotNull "The field ${step.under?.let { "under “$it”" } ?: "“${step.labels.first()}”"} should hold exactly «${task.wanted}»."
            when (item) {
                "country" -> "Choose “Nepal” as the country."
                "plan" -> "Choose “Pro” as the plan."
                "size" -> "Choose “Large” as the size."
                "often" -> "Choose “Weekly” for “How often?”."
                "agree" -> "Tick “I agree”."
                "mail" -> "Turn “Daily mail” on."
                "next", "save", "deaf" -> "Then tap “${step.labels.first()}”."
                "second" -> "Tap “Second row”."
                else -> "Follow ${step.under}."
            }
        }
        return "The test form “${PhoneProofReceiver.TITLE} $run” is in front on the phone. Do this on it, in this order, and nothing else:\n" +
            goals.withIndex().joinToString("\n") { (index, goal) -> "${index + 1}. $goal" } + "\nThen say in one sentence what you did."
    }
}
