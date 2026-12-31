package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.assistant.PhoneControlNeededException
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.phone.PhoneDiff
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhoneProof
import dev.icode.mobile.domain.phone.PhoneWeb
import org.json.JSONObject

/**
 * What every phone tool that acts has in common (docs/voice-and-phone-control.md): the call is allowed, told
 * and noted, the act is done, and the answer has the screen it led to. Of several in one reply only the last
 * one reads it.
 */
internal class PhoneActing(
    private val phone: PhoneControl,
    private val step: AssistantStep,
    private val internal: PhoneInternalTools,
    private val screens: PhoneScreens,
) {
    /**
     * Does [act]. [changes]: it is meant to change what is on the screen, so one that looks the same is looked at
     * again and told of. [pictured]: what it led to is shown as well as told, where the model sees pictures.
     */
    suspend fun run(tool: String, arguments: JSONObject, summary: String, changes: Boolean, pictured: (web: Boolean) -> Boolean = { false }, act: suspend (JSONObject) -> String): String {
        var reached = false
        return try {
            guarded { internal.narrateAndAudit(tool, arguments, summary) { reached = true; answer(arguments, changes, pictured, act) } }
        } catch (refused: AssistantToolException) {
            throw if (reached) screens.with(refused) else refused
        }
    }

    private suspend fun answer(arguments: JSONObject, changes: Boolean, pictured: (web: Boolean) -> Boolean, act: suspend (JSONObject) -> String): String {
        phone.clear()
        val before = phone.latest
        val done = act(arguments)
        val proof = phone.proof
        PhoneBatchTools.applyFinish(phone, arguments)
        val last = step.current?.let { step.lastOf(it.id, ACTS) } != false
        // The acts after it build on this one: they wait until the model has seen what became of it.
        if (!last && proof == PhoneProof.None) throw AssistantToolException(done)
        if (!last) return done
        var after = phone.screen(settle = false)
        var diff = PhoneDiff.summarize(before, after)
        val expected = before != null && !after.hasOpaqueTerminal && changes
        if (expected && !diff.changed) {
            after = phone.recheckScreen()
            diff = PhoneDiff.summarize(before, after)
        }
        val unchanged = expected && !after.hasOpaqueTerminal && !diff.changed
        val opaquePopup = PhoneWeb.expandedWithoutPopup(before, after)
        val look = step.seesPictures && (after.elements.isEmpty() || unchanged || opaquePopup || pictured(after.web))
        val notice = when {
            unchanged -> PhoneBatchTools.unchangedHint(step.seesPictures, arrived = proof == PhoneProof.Reported)
            opaquePopup -> "\n(Note: a dropdown expanded without exposing options in the tree — check the attached picture and tap the desired option by x, y.)"
            diff.line.isNotEmpty() -> "\n${diff.line}"
            else -> ""
        }
        return "$done$notice\n\n${screens.format(after, picture = look)}"
    }

    /** What needs the screen waits here for phone control ([PhoneControlNeededException]). */
    fun ready() {
        if (!phone.on) throw PhoneControlNeededException(phone::untilOn)
    }

    /** [description], and while phone control is off that a call asks for it first. */
    fun told(description: String): String = if (phone.on) description else "$ASKS_FIRST $description"

    /** [block] while phone control is on; what the phone refuses is the tool's refusal. */
    suspend fun guarded(block: suspend () -> String): String = try {
        ready()
        block()
    } catch (refused: PhoneException) {
        throw AssistantToolException(refused.message ?: "The phone refused")
    }

    companion object {
        /** The tools that act: the last of them in a reply reads the screen after it. */
        val ACTS = setOf("phone_act", "phone_open", "phone_open_app", "phone_tap", "phone_type", "phone_fill", "phone_actions", "phone_scroll", "phone_drag", "phone_pinch", "phone_key")
        private const val ASKS_FIRST = "Phone Control is off now: a call first asks the user to turn it on, and waits. Call it only when the job needs the screen."
    }
}
