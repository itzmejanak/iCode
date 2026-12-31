package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.PhoneInstructions
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AgentSlashCommand
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.AssistantAttachmentKind
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.SlashInvocation
import dev.icode.mobile.domain.isAgentPlan
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Single source of truth mapping iCode's unified `(Mode, Permission)` controls into each coding
 * agent's native execution, approval, and PRoot-safe sandbox settings, plus prompt orientation.
 *
 * Android PRoot cannot create Linux user namespaces (`bwrap`), so non-plan Codex turns always run
 * with `dangerFullAccess` while `approvalPolicy` enforces whether actions prompt or auto-run.
 */
internal object AgentExecutionPolicy {
    fun isPlanMode(mode: String?, slashName: String? = null): Boolean =
        isAgentPlan(mode) || isAgentPlan(slashName)

    /**
     * PRoot cannot create user namespaces (`bwrap`), so non-plan Codex turns run with
     * `dangerFullAccess`. Under `dangerFullAccess`, `"on-request"` skips nearly all prompts, so
     * both `AskFirst` and `AutoInWorkspace` request `"untrusted"` and let [AgentPermissionBroker]
     * decide using iCode's shared policy.
     */
    fun codexApprovalPolicy(
        mode: String?,
        permission: AssistantPermission,
        slashName: String? = null,
    ): String = when {
        !isPlanMode(mode, slashName) && permission == AssistantPermission.FullAccess -> "never"
        isPlanMode(mode, slashName) -> "on-request"
        else -> "untrusted"
    }

    fun codexSandboxPolicy(
        mode: String?,
        permission: AssistantPermission,
        slashName: String? = null,
    ): JsonObject = if (isPlanMode(mode, slashName)) {
        buildJsonObject {
            put("type", "readOnly")
            put("networkAccess", false)
        }
    } else {
        buildJsonObject { put("type", "dangerFullAccess") }
    }

    /** DSH only bypasses its plugin gate in `FullAccess`; otherwise every non-meta/non-in-workspace read goes to iCode. */
    fun dshApprovalMode(
        mode: String?,
        permission: AssistantPermission,
        slashName: String? = null,
    ): String = if (!isPlanMode(mode, slashName) && permission == AssistantPermission.FullAccess) "full" else "ask"

    /** Claude uses `"default"` with merged `--settings` `permissions.ask` outside `FullAccess` so `acceptEdits` never skips outside edits. */
    fun claudePermissionMode(
        mode: String?,
        permission: AssistantPermission,
        slashName: String? = null,
    ): String = when {
        isPlanMode(mode, slashName) -> "plan"
        permission == AssistantPermission.FullAccess -> "bypassPermissions"
        else -> "default"
    }

    fun claudeEnforcePolicy(
        mode: String?,
        permission: AssistantPermission,
        slashName: String? = null,
    ): Boolean = isPlanMode(mode, slashName) || permission != AssistantPermission.FullAccess

    /**
     * Per-session OpenCode/LarpCode ruleset (last-match-wins). Outside `FullAccess`, everything asks
     * except pure meta tools, workspace-relative read/search, and iCode MCP transport (gated by `AssistantGate`).
     */
    fun openCodeSessionPermissions(
        mode: String?,
        permission: AssistantPermission,
        slashName: String? = null,
    ): JsonArray = buildJsonArray {
        fun rule(action: String, resource: String, effect: String) = add(
            buildJsonObject {
                put("action", action)
                put("resource", resource)
                put("effect", effect)
            },
        )
        if (!isPlanMode(mode, slashName) && permission == AssistantPermission.FullAccess) {
            rule("*", "*", "allow")
        } else {
            rule("*", "*", "ask")
            listOf("question", "todowrite", "todoread", "read", "glob", "grep", "list", "icode_*", "mcp__icode__*").forEach {
                rule(it, "*", "allow")
            }
            rule("external_directory", "*", "ask")
            rule("read", "/*", "ask")
            rule("read", "*.env", "ask")
            rule("read", "*.env.*", "ask")
            rule("read", "*.env.example", "allow")
        }
    }

    /** A session without tools: a turn whose rule is not accepted must not run. */
    fun openCodeNoTools(): JsonArray = buildJsonArray {
        add(buildJsonObject { put("action", "*"); put("resource", "*"); put("effect", "deny") })
    }

    fun agyMode(
        mode: String?,
        permission: AssistantPermission,
        slashName: String? = null,
    ): String = when {
        isPlanMode(mode, slashName) -> "plan"
        permission == AssistantPermission.FullAccess -> "accept-edits"
        else -> "default"
    }

    /** Builds the outgoing prompt with rules, enabled MCP capabilities (new sessions), what the agent has not seen of the chat ([ChatHandover]), and text files. A command goes alone. */
    fun composePrompt(
        input: String,
        attachments: List<AssistantAttachment>,
        isNewSession: Boolean,
        policy: AgentPolicy,
        superpowerTools: List<AssistantTool> = emptyList(),
        slash: SlashInvocation.Agent? = null,
        unseen: String? = null,
    ): String {
        val textFiles = attachments.filter { it.kind == AssistantAttachmentKind.Text && it.text.isNotEmpty() }
        if (slash != null) {
            return buildString {
                append('/').append(slash.command.name)
                if (slash.args.isNotBlank()) append(' ').append(slash.args)
                if (textFiles.isNotEmpty()) {
                    appendLine().appendLine()
                    textFiles.forEach { file ->
                        appendLine("<attached_file path=\"${file.name}\">").appendLine(file.text).appendLine("</attached_file>")
                    }
                }
            }.trimEnd()
        }
        return buildString {
            if (isNewSession && policy.customInstructions.isNotBlank()) {
                appendLine("<icode_rules>").appendLine(policy.customInstructions.trim()).appendLine("</icode_rules>").appendLine()
            }
            if (isNewSession && superpowerTools.isNotEmpty()) {
                val names = superpowerTools.map { it.name }
                appendLine("<icode_capabilities>")
                appendLine("You have live access to iCode's `icode` MCP server tools: ${names.joinToString(", ")}.")
                appendLine("Use these tools directly when the user asks to inspect/operate the phone, terminals, processes, IDE/LSP, run commands, settings, connected MCP servers, or ask structured questions (`ask_user`).")
                if ("list_files" in names) {
                    appendLine("Phone storage is at /sdcard. If a folder there looks empty or is refused, call `list_files` on it: iCode then asks the user for access.")
                }
                appendLine("If you were given only their names, read a tool's description and its fields before you first use it. Never guess a field.")
                if ("phone_apps" in names) {
                    appendLine(PhoneInstructions.forAgents(names))
                } else if (names.any { it.startsWith("phone_") }) {
                    appendLine("Prefer Internal phone tools (`phone_capabilities`, `phone_foreground`, `phone_packages`, `phone_launch`, `phone_clipboard`, `phone_settings`, `phone_notifications`, `phone_media`, `phone_package_ops`) before UI scraping (`phone_screen`/`phone_tap`). Multi-swipe/large scrolls include deduplicated read-only `Scrolled past` context; act only on the landing screen. An element keeps its number for as long as it exists. Never guess on `AMBIGUOUS` labels (use `package_name`/`component` or `probe_duplicates=true`), respect `SCREEN_CHANGED`/`BACKGROUND_RESTRICTED`/`PERMISSION_DENIED`/`USER_INTERRUPTED` without silent fallback or repeating verified steps, never echo clipboard/notification secrets, and expect confirmation on destructive package ops.")
                }
                if ("phone_hand_over" in names) {
                    appendLine("Call `phone_hand_over` before passwords, payments, CAPTCHAs, or system permission prompts.")
                }
                appendLine("</icode_capabilities>").appendLine()
            }
            unseen?.let { appendLine(it.trimEnd()).appendLine() }
            textFiles.forEach { file ->
                appendLine("<attached_file path=\"${file.name}\">").appendLine(file.text).appendLine("</attached_file>").appendLine()
            }
            append(input.ifBlank { "See the attached file." })
        }
    }

    /** Formats clean task text for structured skill APIs (without duplicating `/skill` or adding preambles). */
    fun skillPromptText(
        slash: AgentSlashCommand,
        args: String,
        attachments: List<AssistantAttachment> = emptyList(),
    ): String {
        val textFiles = attachments.filter { it.kind == AssistantAttachmentKind.Text && it.text.isNotEmpty() }
        val base = args.ifBlank { "Use the ${slash.name} skill." }
        if (textFiles.isEmpty()) return base
        return buildString {
            appendLine(base).appendLine()
            textFiles.forEach { file ->
                appendLine("<attached_file path=\"${file.name}\">").appendLine(file.text).appendLine("</attached_file>")
            }
        }.trimEnd()
    }
}
