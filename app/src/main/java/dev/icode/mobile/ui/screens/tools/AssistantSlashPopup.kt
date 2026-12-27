package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.Divider
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.StatusLabel
import dev.icode.mobile.domain.AgentSlashCommand
import dev.icode.mobile.domain.AgentSlashKind
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.SlashCommandRules
import dev.icode.mobile.domain.SlashInvocation
import dev.icode.mobile.ui.LocalICodeGateway

/**
 * Scrollable, grouped `/` command popup combining live coding-agent commands & skills with
 * runnable iCode app actions (`/model`, `/new`, `/chats`, `/compact`, `/rewind`, `/terminal`,
 * `/agents`, `/settings`). Zero hard truncation caps.
 */
@Composable
internal fun AssistantSlashPopup(
    agents: CodingAgentsState,
    workspace: String?,
    draft: String,
    modifier: Modifier = Modifier,
    onPickInsert: (String) -> Unit,
    onRunAppCommand: (String) -> Unit,
) {
    val trigger = SlashCommandRules.trigger(draft) ?: return
    val active = agents.activeAgent
    val hasWorkspace = workspace != null
    val workspaceKey = workspace.orEmpty()
    val gateway = LocalICodeGateway.current
    LaunchedEffect(active, workspace) {
        if (active != null && active !in agents.loadingCatalog && (agents.slashCommands[active].isNullOrEmpty() || agents.slashCommandsWorkspace[active] != workspaceKey)) {
            gateway.dispatch(CodingAgentIntent.RefreshAgentCatalog(active))
        }
    }
    val activeCommands = active?.let { agents.slashCommands[it] }
    val catalog = remember(active, workspace, activeCommands, hasWorkspace) {
        SlashCommandRules.catalog(
            agentCommands = activeCommands.orEmpty(),
            hasWorkspace = hasWorkspace,
            externalAgent = active != null,
        )
    }
    val matches = remember(catalog, trigger.query) {
        SlashCommandRules.filter(catalog, trigger.query)
    }
    if (matches.isEmpty()) return
    val browsing = trigger.query.isEmpty()
    val groups = remember(matches, browsing) {
        SlashCommandRules.group(matches, browsing)
    }
    val loading = active != null && active in agents.loadingCatalog

    IcodeCard(modifier.fillMaxWidth(), padding = PaddingValues(IcodeSpacing.Space1)) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = IcodeSpacing.Space2, vertical = IcodeSpacing.Space1),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "Commands · ${matches.size}",
                    style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary, fontWeight = FontWeight.SemiBold),
                )
                if (loading) {
                    Text("Refreshing…", style = IcodeType.Caption.copy(color = IcodeColors.TextMuted))
                }
            }
            Divider()
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = IcodeSizes.QuestionAnswers),
            ) {
                groups.forEach { (kind, list) ->
                    if (kind != null) {
                        item(key = "header:${kind.name}") {
                            Text(
                                groupTitle(kind),
                                style = IcodeType.Caption.copy(color = IcodeColors.TextMuted, fontWeight = FontWeight.SemiBold),
                                modifier = Modifier.fillMaxWidth().padding(
                                    start = IcodeSpacing.Space2,
                                    end = IcodeSpacing.Space2,
                                    top = IcodeSpacing.Space2,
                                    bottom = IcodeSpacing.Space1,
                                ),
                            )
                        }
                    }
                    itemsIndexed(list, key = { _, cmd -> "${cmd.kind.name}:${cmd.name.lowercase()}" }) { idx, cmd ->
                        if (idx > 0) Divider()
                        SlashCommandRow(cmd) {
                            when (cmd.kind) {
                                AgentSlashKind.App -> onRunAppCommand(cmd.name.lowercase())
                                AgentSlashKind.Command, AgentSlashKind.Skill -> onPickInsert("/${cmd.name} ")
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Intercepts exact local app commands (such as `/model`) so they execute instead of sending literal chat text. */
internal fun tryRunAppSlashCommand(
    draft: String,
    hasAttachments: Boolean,
    agents: CodingAgentsState,
    hasWorkspace: Boolean,
    onRunAppCommand: (String) -> Unit,
): Boolean {
    if (hasAttachments) return false
    val active = agents.activeAgent
    val catalog = SlashCommandRules.catalog(
        agentCommands = active?.let { agents.slashCommands[it] }.orEmpty(),
        hasWorkspace = hasWorkspace,
        externalAgent = active != null,
    )
    val invocation = SlashCommandRules.parseInvocation(draft.trim(), catalog)
    if (invocation !is SlashInvocation.App) return false
    onRunAppCommand(invocation.name)
    return true
}

@Composable
private fun SlashCommandRow(cmd: AgentSlashCommand, onClick: () -> Unit) {
    val badge = when (cmd.kind) {
        AgentSlashKind.App -> "Open"
        AgentSlashKind.Skill -> "Skill"
        AgentSlashKind.Command -> if (cmd.argumentHint.isBlank()) "Run" else null
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = IcodeSpacing.Space2, vertical = IcodeSpacing.Space2),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
                Text(
                    "/${cmd.name}",
                    style = IcodeType.MonoSmall.copy(color = IcodeColors.Accent, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (cmd.argumentHint.isNotBlank()) {
                    Text(
                        cmd.argumentHint,
                        style = IcodeType.Caption.copy(color = IcodeColors.TextMuted),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (cmd.description.isNotBlank()) {
                Text(
                    cmd.description,
                    style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        badge?.let { StatusLabel(it, IcodeColors.TextSecondary) }
    }
}

private fun groupTitle(kind: AgentSlashKind): String = when (kind) {
    AgentSlashKind.Command -> "Commands"
    AgentSlashKind.Skill -> "Skills"
    AgentSlashKind.App -> "App"
}
