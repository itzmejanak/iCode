package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.AssistantToolKind
import org.json.JSONObject

/** Gives a step that is the user's alone to the user, and goes on once they tap Done (docs/voice-and-phone-control.md). */
internal class PhoneHandOverTool(private val phone: PhoneControl, private val step: AssistantStep, private val acting: PhoneActing, private val screens: PhoneScreens) : AssistantTool {
    override val name = "phone_hand_over"
    override val description = "Hands a step to the user — a password, a payment, a CAPTCHA, a permission dialog, or a view Android withholds — and waits until they tap Done."
    override val parameters = listOf(AssistantParameter("reason", "What the user should do, in one sentence"))
    override val kind = AssistantToolKind.Read
    override val buildsOn = ON_THE_PHONE

    override fun summary(arguments: JSONObject) = "Hand over: ${arguments.optString("reason").take(SUMMARY)}"

    /** Waiting needs no phone control: only the screen after it does. */
    override suspend fun run(arguments: JSONObject): String {
        step.handOver(arguments.text("reason"))
        val done = "The user says they are done."
        return if (phone.on) acting.guarded { "$done\n\n${screens.read()}" } else done
    }

    private companion object {
        const val SUMMARY = 60
    }
}
