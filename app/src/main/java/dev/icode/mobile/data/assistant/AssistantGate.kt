package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.assistant.tools.AssistantWorkspace
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AssistantAnswer
import dev.icode.mobile.domain.AssistantAsk
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantPermissions
import dev.icode.mobile.domain.AssistantReach
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.phone.PhoneNeeds
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The gate every call passes (docs/assistant-and-mcp.md): what it reaches outside the
 * chat's place, less what the chat opened, and the chat's mode decide whether it asks, once. An act in
 * an app on the phone asks about the app alone, as a folder outside does: allowed there for the chat,
 * it runs (docs/voice-and-phone-control.md). What a phone tool needs of the user's settings, [PhoneNeeds] says.
 */
internal class AssistantGate(
    private val tool: AssistantTool,
    private val place: AssistantWorkspace,
    private val chats: AssistantChats,
    private val page: AssistantPage,
    private val questions: AssistantQuestions,
    /** The chat the turn is in: its place and its session. */
    private val workspace: String?,
    private val session: String,
    /** The chat's mode now: the setting, raised by its own answers. */
    private val permission: () -> AssistantPermission,
    /** The call running now: what an approval is about. */
    private val calling: () -> AssistantCall?,
    /** Shared assistant & phone-control policy tiers (#82). */
    private val policy: () -> AgentPolicy = { AgentPolicy() },
    /** A file change's counts and diff, from the call that made them. */
    private val counted: (AssistantCall, AssistantFileChange) -> Unit,
) : AssistantTool by tool {
    /** Asked of a tool before it gets its gate: [tool]'s own answer would have none. */
    override val reading: AssistantTool? get() = null

    override suspend fun run(arguments: JSONObject): String {
        while (true) {
            try {
                return runGated(arguments)
            } catch (need: AssistantPermissionNeededException) {
                val granted = questions.requestPermission(need.permission, need.message ?: "${need.permission.label} is needed.", calling()?.summary ?: "Working…")
                if (!granted) throw AssistantToolException("${need.permission.label} was not granted.")
            } catch (off: PhoneControlNeededException) {
                // Then from the start: only with the screen it is known which app the call acts in, and that one is asked about.
                if (!questions.phoneControl(off.untilOn, calling()?.summary ?: "Working…")) throw AssistantToolException(PHONE_STAYS_OFF)
            }
        }
    }

    private suspend fun runGated(given: JSONObject): String {
        // Asked about is the tool that does it, with what that one gets.
        val handed = this.tool.handsOn(given)
        val tool = handed?.tool ?: this.tool
        val arguments = handed?.arguments ?: given
        // The user is not asked about a call that cannot run.
        AssistantToolForm.misnamed(tool.name, tool.parameters, arguments)?.let { throw AssistantToolException(it) }
        tool.ready()
        val needs = PhoneNeeds.of(tool.name, arguments)
        val tiers = needs?.let { policy().phoneTiers }.orEmpty()
        needs?.refusal(tiers)?.let { throw AssistantToolException(it.format()) }
        val always = tool.asksAlways || needs?.asks(tiers) == true
        val opened = chats.roots(workspace, session)
        val outside = place.outside(tool.reach(arguments)).filterNot { path -> opened.any { AssistantPermissions.within(path, it) } }
        val actor = tool as? AssistantPlaceActor
        val actsIn = actor?.places(arguments).orEmpty()
        val elsewhere = actsIn.filterNot { AssistantPermissions.placeAllowed(opened, it) }
        val allowed = opened.toMutableSet()
        // A place answers for its calls: asked about until opened, then they run.
        val kind = when {
            actor == null -> tool.kindOf(arguments)
            actsIn.isNotEmpty() -> AssistantToolKind.Read
            else -> actor.placeless
        }
        val asks = AssistantPermissions.ask(permission(), kind, outside.isNotEmpty() || elsewhere.isNotEmpty(), always)
        if (asks != null) {
            val call = calling() ?: throw AssistantToolException("Nothing to ask about")
            val reaches = when {
                asks != AssistantAsk.Outside -> listOf(null)
                elsewhere.isNotEmpty() -> elsewhere.map { AssistantReach(listOf(it.name), listOf(it.root), place = it) }
                else -> listOf(AssistantReach(outside, outside.mapNotNull(place::rootOf).distinct()))
            }
            for (reach in reaches) {
                // The answer before may cover it, as any app does for Android's own bars.
                if (reach?.place?.let { AssistantPermissions.placeAllowed(allowed, it) } == true) continue
                when (questions.approve(call, tool.detail(arguments), tool.code(arguments), reach, always)) {
                    AssistantAnswer.Allow -> Unit
                    AssistantAnswer.AllowInChat -> {
                        if (reach != null) chats.open(workspace, session, reach.roots) else chats.allowInWorkspace(workspace, session)
                        page.refresh(workspace, session)
                    }
                    AssistantAnswer.Deny -> throw AssistantToolException(AssistantPermissions.denied(asks, outside, reach?.place))
                }
                allowed += reach?.roots ?: actsIn.map { it.root }
            }
        }
        val onItsWay = AssistantAllowed { place ->
            AssistantPermissions.ask(permission(), AssistantToolKind.Read, outside = !AssistantPermissions.placeAllowed(allowed, place)) == null
        }
        return withContext(onItsWay) { tool.run(arguments) }.also {
            (tool as? AssistantFileChanger)?.let { changer ->
                changer.lastChanges?.let { changes ->
                    calling()?.let { counted(it, AssistantFileChange(changes, changer.lastDiff)) }
                }
            }
        }
    }

    private companion object {
        const val PHONE_STAYS_OFF = "The user keeps Phone Control off for now. Do what works without the screen, and say what is missing. Do not ask for it again."
    }
}
