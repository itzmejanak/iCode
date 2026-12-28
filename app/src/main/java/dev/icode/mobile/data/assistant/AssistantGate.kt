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
import dev.icode.mobile.domain.LineChanges
import dev.icode.mobile.domain.phone.ControlTier
import dev.icode.mobile.domain.phone.PhoneCapabilityMatrix
import dev.icode.mobile.domain.phone.PhoneErrorCode
import dev.icode.mobile.domain.phone.PhoneStepOutcome
import org.json.JSONObject

/**
 * The gate every call passes (docs/assistant-and-mcp.md): what it reaches outside the
 * chat's place, less what the chat opened, and the chat's mode decide whether it asks, once. An act in
 * an app on the phone asks about the app alone, as a folder outside does: allowed there for the chat,
 * it runs (docs/voice-and-phone-control.md).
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
    /** A file change's lines, counted by the call that made them. */
    private val counted: (AssistantCall, LineChanges) -> Unit,
) : AssistantTool by tool {
    override suspend fun run(arguments: JSONObject): String {
        while (true) {
            try {
                return runGated(arguments)
            } catch (need: AssistantPermissionNeededException) {
                val granted = questions.requestPermission(need.permission, need.message ?: "${need.permission.label} is needed.", calling()?.summary ?: "Working…")
                if (!granted) throw AssistantToolException("${need.permission.label} was not granted.")
            }
        }
    }

    private suspend fun runGated(arguments: JSONObject): String {
        val hasIntent = arguments.optString("link").isNotBlank() || arguments.optString("action").isNotBlank() ||
            arguments.optString("data_uri").isNotBlank() || arguments.optString("file_path").isNotBlank()
        val category = PhoneCapabilityMatrix.policyCategoryForTool(
            toolName = tool.name,
            action = arguments.optString("action").takeIf { it.isNotBlank() },
            hasIntent = hasIntent,
            resolveOnly = arguments.optBoolean("resolve_only", false),
        )
        val tier = category?.let { policy().tierFor(it) }
        if (category != null && tier == ControlTier.Never) {
            throw AssistantToolException(
                PhoneStepOutcome.Error(
                    code = PhoneErrorCode.PERMISSION_DENIED,
                    message = "${category.label} is disabled (Never) in Settings › Assistant › Phone Control",
                    layer = category.layer,
                    recovery = "Ask the user to adjust this category tier in Settings › Assistant › Phone Control",
                ).format(),
            )
        }
        val opAction = arguments.optString("action").trim().lowercase()
        val destructivePkgOp = tool.name == "phone_package_ops" && opAction in setOf("install", "uninstall", "force_stop")
        val forceConfirm = tool.asksAlways || tier == ControlTier.Confirm || destructivePkgOp
        val opened = chats.roots(workspace, session)
        val outside = place.outside(tool.reach(arguments)).filterNot { path -> opened.any { AssistantPermissions.within(path, it) } }
        val actor = tool as? AssistantPlaceActor
        val actsIn = actor?.place(arguments)
        val elsewhere = actsIn?.takeIf { !AssistantPermissions.placeAllowed(opened, it) }
        // A place answers for its calls: asked about until opened, then they run.
        val kind = when {
            actor == null -> tool.kind
            actsIn != null -> AssistantToolKind.Read
            else -> actor.placeless
        }
        val asks = AssistantPermissions.ask(permission(), kind, outside.isNotEmpty() || elsewhere != null, forceConfirm)
        if (asks != null) {
            val call = calling() ?: throw AssistantToolException("Nothing to ask about")
            val reach = when {
                asks != AssistantAsk.Outside -> null
                elsewhere != null -> AssistantReach(listOf(elsewhere.name), listOf(elsewhere.root), place = elsewhere)
                else -> AssistantReach(outside, outside.mapNotNull(place::rootOf).distinct())
            }
            when (questions.approve(call, tool.detail(arguments), tool.code(arguments), reach, forceConfirm)) {
                AssistantAnswer.Allow -> Unit
                AssistantAnswer.AllowInChat -> {
                    if (reach != null) chats.open(workspace, session, reach.roots) else chats.allowInWorkspace(workspace, session)
                    page.refresh(workspace, session)
                }
                AssistantAnswer.Deny -> throw AssistantToolException(AssistantPermissions.denied(asks, outside, elsewhere))
            }
        }
        return tool.run(arguments).also {
            (tool as? AssistantFileChanger)?.lastChanges?.let { changes -> calling()?.let { counted(it, changes) } }
        }
    }
}
