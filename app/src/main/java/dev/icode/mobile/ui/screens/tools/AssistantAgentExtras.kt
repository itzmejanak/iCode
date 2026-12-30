package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.Divider
import dev.icode.mobile.designsystem.IcodeBottomSheet
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeListRow
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTextButton
import dev.icode.mobile.designsystem.IcodeTextField
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.NoticeCard
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.domain.AgentCheckpointSummary
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantStepStatus
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.RelativeTime
import dev.icode.mobile.ui.LocalICodeGateway

/** Automatic pre-turn workspace checkpoint sheet for rewinding agent edits. */
@Composable
internal fun AgentCheckpointsSheet(
    workspace: String,
    checkpoints: List<AgentCheckpointSummary>,
    modifier: Modifier,
    onClose: () -> Unit,
) {
    val gateway = LocalICodeGateway.current
    LaunchedEffect(workspace) { gateway.dispatch(CodingAgentIntent.LoadCheckpoints(workspace)) }
    IcodeBottomSheet(title = "Workspace Rewind", subtitle = "Automatic snapshots taken before each turn", onClose = onClose, modifier = modifier) {
        if (checkpoints.isEmpty()) {
            Hint("No checkpoints recorded for this workspace yet.")
        } else {
            checkpoints.forEachIndexed { idx, cp ->
                if (idx > 0) Divider()
                IcodeListRow(
                    title = cp.message.ifBlank { "Turn snapshot" },
                    subtitle = listOfNotNull(
                        cp.createdAt.takeIf { it > 0L }?.let(RelativeTime::since),
                        cp.fileCount.takeIf { it > 0 }?.let { if (it == 1) "1 file" else "$it files" },
                    ).joinToString(" · ").ifBlank { null },
                    subtitleStyle = IcodeType.Caption,
                    trailing = {
                        SecondaryButton("Restore", { gateway.dispatch(CodingAgentIntent.RewindCheckpoint(workspace, cp.id)); onClose() }, compact = true)
                    },
                )
            }
        }
    }
}

/** Resolves displayed step output, preferring fetched full detail over truncated inline output. */
internal fun resolvedStepOutput(step: AssistantEntry.Step, agents: CodingAgentsState): String? =
    agents.toolDetails[step.call.id]?.takeIf { it.isNotBlank() } ?: step.output?.takeIf { it.isNotEmpty() }

/** Optional full-output loader shown inside StepPage only for harnesses supporting clean tool-detail fetch. */
@Composable
internal fun ExternalStepDetailAction(step: AssistantEntry.Step, agents: CodingAgentsState, sessionId: String?) {
    val active = agents.activeAgent ?: return
    if (!active.capabilities.supportsToolDetail || sessionId == null) return
    val stopped = step.status == AssistantStepStatus.Stopped
    if (step.status != AssistantStepStatus.Done && step.status != AssistantStepStatus.Failed && !stopped) return
    if (step.call.id in agents.toolDetails) {
        if (agents.toolDetails[step.call.id].isNullOrBlank()) Hint("No additional output available")
        return
    }
    val out = step.output
    val looksTruncated = out.isNullOrBlank() || stopped || "more ⋯" in out || out.endsWith("…") || out.length >= FULL_DETAIL_THRESHOLD
    if (!looksTruncated) return
    val gateway = LocalICodeGateway.current
    SecondaryButton("Load full output", { gateway.dispatch(CodingAgentIntent.FetchToolDetail(active, sessionId, step.call.id)) }, compact = true)
}

private const val FULL_DETAIL_THRESHOLD = 2_000

/** Compact strip showing live shell commands running inside an external agent session with Stop. */
@Composable
internal fun AgentRunningCommandsBar(agents: CodingAgentsState, sessionId: String?, modifier: Modifier = Modifier) {
    val active = agents.activeAgent ?: return
    val commands = agents.runningCommands
    if (commands.isEmpty() || sessionId == null) return
    val gateway = LocalICodeGateway.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
        commands.forEach { cmd ->
            IcodeCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = IcodeSpacing.Space2, vertical = IcodeSpacing.Space1)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                    Icon(Icons.Outlined.Terminal, contentDescription = null, tint = IcodeColors.Accent, modifier = Modifier.size(IcodeSizes.IconSm))
                    Text(cmd.command.ifBlank { cmd.id }, style = IcodeType.MonoSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (cmd.canStop) SecondaryButton("Stop", { gateway.dispatch(CodingAgentIntent.KillAgentCommand(active, sessionId, cmd.id)) }, compact = true)
                }
            }
        }
    }
}

/** Approval/question cards routed from any external coding agent, scoped to [sessionId]. */
@Composable
internal fun AgentPendingActionCards(actions: List<AgentPendingAction>, modifier: Modifier = Modifier, sessionId: String? = null) {
    if (actions.isEmpty()) return
    val visible = actions.filter { sessionId == null || it.localSessionId == null || it.localSessionId == sessionId }
    val elsewhere = actions.size - visible.size
    val gateway = LocalICodeGateway.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
        visible.forEach { action ->
            if (action.kind == "question") {
                var reply by rememberSaveable(action.id) { mutableStateOf("") }
                NoticeCard(IcodeTone.Warning, Modifier.fillMaxWidth(), title = action.title) {
                    if (action.detail.isNotBlank()) Text(action.detail, style = IcodeType.Caption, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    if (action.options.isNotEmpty()) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
                            action.options.forEach { opt ->
                                SecondaryButton(opt, { gateway.dispatch(CodingAgentIntent.AnswerAgentAction(action, "answer", answer = opt)) }, Modifier.fillMaxWidth())
                            }
                        }
                    } else {
                        IcodeTextField(reply, { reply = it }, Modifier.fillMaxWidth(), placeholder = "Type your answer…")
                        PrimaryButton("Send", { gateway.dispatch(CodingAgentIntent.AnswerAgentAction(action, "answer", answer = reply.trim())); reply = "" }, Modifier.fillMaxWidth(), enabled = reply.isNotBlank())
                    }
                    IcodeTextButton("Skip", { gateway.dispatch(CodingAgentIntent.AnswerAgentAction(action, "deny")) }, Modifier.fillMaxWidth())
                }
            } else {
                NoticeCard(IcodeTone.Warning, Modifier.fillMaxWidth(), title = action.title) {
                    Text("${action.agent.displayName} · ${action.detail}".trim(), style = IcodeType.MonoSmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                        SecondaryButton("Deny", { gateway.dispatch(CodingAgentIntent.AnswerAgentAction(action, "deny")) }, Modifier.weight(1f))
                        PrimaryButton("Allow once", { gateway.dispatch(CodingAgentIntent.AnswerAgentAction(action, "approve")) }, Modifier.weight(1f))
                    }
                }
            }
        }
        if (elsewhere > 0) {
            Text(
                if (elsewhere == 1) "1 approval waiting in another chat." else "$elsewhere approvals waiting in other chats.",
                style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary),
            )
        }
    }
}

/** Durable follow-up queue strip above the composer when an external agent is active. */
@Composable
internal fun AgentQueueStrip(agents: CodingAgentsState, workspace: String?, session: String?, modifier: Modifier = Modifier) {
    val queued = session?.let { agents.queued[it] }.orEmpty()
    if (queued.isEmpty()) return
    val gateway = LocalICodeGateway.current
    IcodeCard(modifier.fillMaxWidth(), padding = PaddingValues(IcodeSpacing.Space2)) {
        Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
            queued.forEach { item ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1)) {
                    Icon(Icons.Outlined.Schedule, contentDescription = "Queued", tint = IcodeColors.Accent, modifier = Modifier.size(IcodeSizes.IconSm))
                    Text(item.text.ifBlank { "${item.attachments.size} attachment(s)" }, style = IcodeType.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    SecondaryButton("Send now", { gateway.dispatch(CodingAgentIntent.SteerQueuedMessage(workspace, item.session, item.id)) }, compact = true)
                    IconButton(onClick = { gateway.dispatch(CodingAgentIntent.CancelQueuedMessage(item.session, item.id)) }, modifier = Modifier.size(IcodeSizes.BadgeSm)) {
                        Icon(Icons.Outlined.Close, contentDescription = "Remove queued", tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconSm))
                    }
                }
            }
        }
    }
}
