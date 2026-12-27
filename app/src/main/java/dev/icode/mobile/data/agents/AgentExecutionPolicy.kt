package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AgentSlashCommand
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.AssistantAttachmentKind
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.SlashInvocation
import kotlinx.serialization.json.JsonObject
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
        mode.equals("plan", ignoreCase = true) || slashName.equals("plan", ignoreCase = true)

    fun codexApprovalPolicy(
        mode: String?,
        permission: AssistantPermission,
        slashName: String? = null,
    ): String = when {
        !isPlanMode(mode, slashName) && permission == AssistantPermission.FullAccess -> "never"
        !isPlanMode(mode, slashName) && permission == AssistantPermission.AskFirst -> "untrusted"
        else -> "on-request"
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

    fun dshApprovalMode(
        mode: String?,
        permission: AssistantPermission,
        slashName: String? = null,
    ): String = when {
        isPlanMode(mode, slashName) || permission == AssistantPermission.AskFirst -> "ask"
        permission == AssistantPermission.AutoInWorkspace -> "edits"
        else -> "full"
    }

    fun claudePermissionMode(
        mode: String?,
        permission: AssistantPermission,
        slashName: String? = null,
    ): String = when {
        isPlanMode(mode, slashName) -> "plan"
        permission == AssistantPermission.FullAccess -> "bypassPermissions"
        permission == AssistantPermission.AutoInWorkspace -> "acceptEdits"
        else -> "default"
    }

    fun openCodeAutoApprove(mode: String?, permission: AssistantPermission): Boolean =
        !isPlanMode(mode) && permission == AssistantPermission.FullAccess

    fun agyMode(
        mode: String?,
        permission: AssistantPermission,
        slashName: String? = null,
    ): String = when {
        isPlanMode(mode, slashName) -> "plan"
        permission == AssistantPermission.AskFirst -> "default"
        else -> "accept-edits"
    }

    fun agyAutoApprove(
        mode: String?,
        permission: AssistantPermission,
        slashName: String? = null,
    ): Boolean = !isPlanMode(mode, slashName) && permission == AssistantPermission.FullAccess

    /** Builds the outgoing prompt with rules, enabled MCP capabilities (new sessions), and text files. */
    fun composePrompt(
        input: String,
        attachments: List<AssistantAttachment>,
        isNewSession: Boolean,
        policy: AgentPolicy,
        superpowerTools: List<AssistantTool> = emptyList(),
        slash: SlashInvocation.Agent? = null,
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
                if ("phone_hand_over" in names) {
                    appendLine("Call `phone_hand_over` before passwords, payments, CAPTCHAs, or system permission prompts.")
                }
                appendLine("</icode_capabilities>").appendLine()
            }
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
