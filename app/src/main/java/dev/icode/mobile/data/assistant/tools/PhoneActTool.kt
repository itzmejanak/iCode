package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantAllowed
import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.data.assistant.AssistantPlaceActor
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.AssistantElsewhere
import dev.icode.mobile.domain.AssistantPermissions
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.PhoneBatchCapacity
import dev.icode.mobile.domain.phone.PhoneCarry
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhoneStep
import kotlinx.coroutines.currentCoroutineContext
import org.json.JSONObject

/**
 * Everything that is done on the phone's screen, one step or several in one call, and the screen it led to
 * (docs/phone-control-engine.md, 6). One is made for each turn, so what *copy* keeps ends with it.
 */
internal class PhoneActTool(
    private val phone: PhoneControl,
    private val acting: PhoneActing,
    private val screens: PhoneScreens,
    private val capacity: PhoneBatchCapacity,
    private val vision: Boolean,
) : AssistantTool, AssistantPlaceActor {
    private val carry = PhoneCarry()

    override val name = "phone_act"
    override val description = acting.told(
        "Does things on the phone's screen and returns the screen they led to. " +
        (if (capacity.smartBatching) "Give every step you can foresee in one call, up to ${capacity.most}, in order: a whole form, a choice, the button, and what comes after it. " else "Step-by-step mode is on: one step per call. ") +
        "Each step is proven before the next one starts. At the first that is refused or cannot be confirmed it stops, tells what was done, and touches nothing more.",
    )
    override val parameters = listOf(
        AssistantParameter("steps", "The steps, in order", AssistantParameterType.Items(AssistantParameterType.Fields(PhoneActSteps.fields(vision)))),
        PhoneBatchTools.finishParam,
    )
    override val kind = AssistantToolKind.Change
    override val buildsOn = ON_THE_PHONE

    override fun summary(arguments: JSONObject): String = PhoneSummaries.of(name, arguments, phone.latest)

    override fun place(arguments: JSONObject): AssistantElsewhere? = places(arguments).firstOrNull()

    /**
     * The app in front, for the steps before one that leaves it, and what the others open; an app that is opened and
     * nothing more is not asked about. In an app that a key leads to they go on only if the user has allowed it.
     */
    override fun places(arguments: JSONObject): List<AssistantElsewhere> = runCatching {
        val steps = steps(arguments)
        fun JSONObject.does(act: String) = optString("act").trim().equals(act, ignoreCase = true)
        val leaves = steps.indexOfFirst { it.does("open") }
        val here = if (leaves < 0) steps else steps.take(leaves)
        val inFront = here.filterNot { it.does("wait") }.mapNotNull { step ->
            (PhoneSummaries.app(PhoneActSteps.oldName(step), step, phone.latest)?.second ?: phone.appInFront)?.let(::app)
        }
        val opened = steps.withIndex().filter { (_, step) -> step.does("open") }.mapNotNull { (at, step) ->
            val actsThere = steps.drop(at + 1).takeWhile { !it.does("open") }.any { !it.does("wait") }
            runCatching { PhoneOpening.place(PhoneOpening.request(step, phone), phone, actsThere) }.getOrNull()
        }
        (inFront + opened).distinct()
    }.getOrDefault(emptyList())

    override fun ready() = acting.ready()

    override suspend fun run(arguments: JSONObject): String {
        val given = steps(arguments)
        return acting.run(name, arguments, summary(arguments), changes = given.any { it.optString("act").trim().lowercase() !in STILL }) {
            val steps = given.mapIndexed { index, step -> PhoneActSteps.step(index, step, vision, screens::point, phone) }
            // A number stands for what the model has read, words do not; and what an app is opened over is not looked at.
            if (phone.latest == null && steps.first() !is PhoneStep.Open && steps.all { it.element == null }) phone.screen()
            val allowed = currentCoroutineContext()[AssistantAllowed]
            val report = phone.runSteps(steps, carry) { app ->
                val place = app(app)
                if (allowed?.allows?.invoke(place) != false) null else "${place.name} is in front now, and the user was not asked about acting there. Go on with a new call"
            }
            // One that stopped early did not do what it was asked: it is a refusal, and what it did do is in its words.
            if (report.aborted) throw PhoneException(report.format())
            report.format()
        }
    }

    private fun app(packageName: String) = phone.label(packageName).let { AssistantElsewhere(it, AssistantPermissions.appRoot(packageName), AssistantElsewhere.Kind.App) }

    private fun steps(arguments: JSONObject): List<JSONObject> {
        val raw = arguments.optJSONArray("steps") ?: throw AssistantToolException("Give “steps”, a list of objects such as {\"act\": \"tap\", \"element\": 3}")
        if (raw.length() == 0) throw AssistantToolException("Give at least one step in “steps”")
        return (0 until raw.length()).map { raw.optJSONObject(it) ?: throw AssistantToolException("steps[$it] must be an object") }
    }

    private companion object {
        /** They leave the screen as it is. */
        val STILL = setOf("wait", "copy")
    }
}
