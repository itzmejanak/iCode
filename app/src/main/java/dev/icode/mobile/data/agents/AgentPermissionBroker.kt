package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantChats
import dev.icode.mobile.data.assistant.AssistantGate
import dev.icode.mobile.data.assistant.AssistantPage
import dev.icode.mobile.data.assistant.AssistantQuestions
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.tools.AssistantWorkspace
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AssistantAnswer
import dev.icode.mobile.domain.AssistantAsk
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantCode
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantPermissions
import dev.icode.mobile.domain.AssistantReach
import dev.icode.mobile.domain.AssistantToolKind
import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Single shared permission broker for all external coding agents and iCode's loopback MCP bridge.
 *
 * Evaluates every normalized [AgentPermissionRequest] through the exact same [AssistantPermissions]
 * rules used by the built-in assistant, serializes concurrent prompts with a [Mutex] so queued siblings
 * re-evaluate after "Allow in <workspace>" or "Allow in Chat", and always replies `"approve"` (once)
 * so harness-side allowlists never override iCode's per-chat grants.
 */
internal object AgentPermissionBroker {
    sealed interface Decision {
        data object AutoAllow : Decision
        data class Ask(
            val asks: AssistantAsk,
            val call: AssistantCall,
            val detail: String,
            val code: List<AssistantCode>,
            val reach: AssistantReach?,
            val outside: List<String>,
            val always: Boolean,
        ) : Decision
    }

    fun evaluate(
        request: AgentPermissionRequest,
        place: AssistantWorkspace,
        setting: AssistantPermission,
        allowedInWorkspace: Boolean,
        openedRoots: Set<String>,
        inWorkspace: Boolean,
        planMode: Boolean = false,
        allowedReadPaths: Set<String> = emptySet(),
    ): Decision {
        // iCode MCP tools are gated directly by AssistantGate inside AgentMcpBridge so there is one card, never two.
        if (request.isIcodeMcpTool) return Decision.AutoAllow

        val resolvedFiles = mutableListOf<File>()
        val unresolvedExternal = mutableListOf<String>()
        request.paths.forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return@forEach
            if (request.kind == AssistantToolKind.Read && trimmed in allowedReadPaths) return@forEach
            val resolved = runCatching { place.resolve(trimmed) }.getOrNull()
            if (resolved != null) {
                val guest = place.guestOf(resolved)
                if (request.kind == AssistantToolKind.Read && guest in allowedReadPaths) return@forEach
                resolvedFiles += resolved
            } else if (trimmed.startsWith('/')) {
                unresolvedExternal += trimmed
            }
        }

        val outsideList = (place.outside(resolvedFiles) + unresolvedExternal)
            .distinct()
            .filterNot { path -> openedRoots.any { AssistantPermissions.within(path, it) } }
            .toMutableList()
        if (request.forceOutside && outsideList.isEmpty() && inWorkspace) {
            request.paths
                .map(String::trim)
                .filter { it.isNotEmpty() && openedRoots.none { root -> AssistantPermissions.within(it, root) } }
                .forEach { if (it !in outsideList) outsideList += it }
        }

        val effective = if (planMode && request.kind != AssistantToolKind.Read) {
            AssistantPermission.AskFirst
        } else {
            AssistantPermissions.effective(setting, allowedInWorkspace, inWorkspace)
        }
        val asks = AssistantPermissions.ask(effective, request.kind, outsideList.isNotEmpty(), request.always)
            ?: return Decision.AutoAllow

        val call = AssistantCall(
            id = request.id,
            tool = request.toolName,
            arguments = request.paths.firstOrNull().orEmpty().ifBlank { request.detail },
            summary = request.summary.ifBlank { request.toolName },
            kind = request.kind,
        )
        val reach = if (asks == AssistantAsk.Outside) {
            AssistantReach(outsideList, outsideList.mapNotNull(place::rootOf).distinct())
        } else {
            null
        }
        return Decision.Ask(asks, call, request.detail, request.code, reach, outsideList, request.always)
    }

    suspend fun resolve(
        request: AgentPermissionRequest,
        place: AssistantWorkspace,
        chats: AssistantChats,
        page: AssistantPage,
        questions: AssistantQuestions,
        workspace: String?,
        session: String,
        setting: () -> AssistantPermission,
        planMode: Boolean,
        allowedReadPaths: Set<String>,
        promptMutex: Mutex,
        reply: suspend (decision: String, message: String) -> Unit,
    ) {
        val inWorkspace = workspace != null
        val fast = evaluate(
            request = request,
            place = place,
            setting = setting(),
            allowedInWorkspace = chats.allowedInWorkspace(workspace, session),
            openedRoots = chats.roots(workspace, session),
            inWorkspace = inWorkspace,
            planMode = planMode,
            allowedReadPaths = allowedReadPaths,
        )
        val storageNeed = { if (request.isIcodeMcpTool) null else place.storageNeed(request.paths) }
        if (fast is Decision.AutoAllow && storageNeed() == null) {
            reply("approve", "")
            return
        }
        promptMutex.withLock {
            storageNeed()?.let { need ->
                if (!questions.requestPermission(need.permission, need.message.orEmpty(), request.summary)) {
                    reply("deny", "${need.permission.label} was not granted.")
                    return
                }
            }
            val fresh = evaluate(
                request = request,
                place = place,
                setting = setting(),
                allowedInWorkspace = chats.allowedInWorkspace(workspace, session),
                openedRoots = chats.roots(workspace, session),
                inWorkspace = inWorkspace,
                planMode = planMode,
                allowedReadPaths = allowedReadPaths,
            )
            if (fresh is Decision.AutoAllow) {
                reply("approve", "")
                return
            }
            val ask = fresh as Decision.Ask
            when (questions.approve(ask.call, ask.detail, ask.code, ask.reach, ask.always)) {
                AssistantAnswer.Allow -> reply("approve", "")
                AssistantAnswer.AllowInChat -> {
                    if (ask.reach != null) chats.open(workspace, session, ask.reach.roots)
                    else chats.allowInWorkspace(workspace, session)
                    page.refresh(workspace, session)
                    reply("approve", "")
                }
                AssistantAnswer.Deny -> reply("deny", AssistantPermissions.denied(ask.asks, ask.outside))
            }
        }
    }

    /** Wraps every iCode superpower tool offered over [AgentMcpBridge] in [AssistantGate]. */
    fun wrapMcpTools(
        tools: List<AssistantTool>,
        place: AssistantWorkspace,
        chats: AssistantChats,
        page: AssistantPage,
        questions: AssistantQuestions?,
        workspace: String?,
        session: String,
        setting: () -> AssistantPermission,
        policy: () -> AgentPolicy = { AgentPolicy() },
        calling: () -> AssistantCall?,
    ): List<AssistantTool> {
        if (questions == null) return tools
        val permission = {
            AssistantPermissions.effective(setting(), chats.allowedInWorkspace(workspace, session), workspace != null)
        }
        return tools.map { tool ->
            AssistantGate(tool, place, chats, page, questions, workspace, session, permission, calling, policy) { _, _ -> }
        }
    }
}
