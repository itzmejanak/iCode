package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.PhoneBatchCapacity

/**
 * The phone's tools as phone-control-engine.md, 6 has them: nine, each for a whole job, in place of the 24 of
 * [PhoneTools]. One is made for each turn. Only the debug build can choose them until they have proven better
 * ([PhoneToolChoice]).
 */
internal class PhoneToolSet(
    private val phone: PhoneControl,
    private val step: AssistantStep,
    private val capacity: PhoneBatchCapacity = PhoneBatchCapacity.Auto,
    policy: () -> AgentPolicy = { AgentPolicy() },
) {
    private val internal = PhoneInternalTools(phone, step, policy)
    private val screens = PhoneScreens(phone, step)
    private val acting = PhoneActing(phone, step, internal, screens)

    init { phone.resetTurnApp() }

    /** Offered while phone control is off too: phone_see and phone_act ask for it then. The others work without it. */
    fun all(includeVision: Boolean = true): List<AssistantTool> = listOf(
        PhoneSeeTool(phone, internal, acting, screens, includeVision),
        PhoneActTool(phone, acting, screens, capacity, includeVision),
        PhoneOpenTool(phone, internal, acting),
        PhoneAppsTool(phone, internal, screens),
        PhoneClipboardTool(phone, internal),
        PhoneNotificationsTool(phone, internal),
        PhoneMediaTool(phone, internal),
        PhoneSettingsTool(phone, internal),
        PhoneHandOverTool(phone, step, acting, screens),
    )
}
