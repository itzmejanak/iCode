package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.icode.mobile.designsystem.IcodeActionSheet
import dev.icode.mobile.designsystem.IcodeBottomSheet
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeConfirmSheet
import dev.icode.mobile.designsystem.IcodeMenuAction
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.designsystem.rememberSheetPages
import dev.icode.mobile.domain.AssistantApproval
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantStepRules
import dev.icode.mobile.domain.AssistantStepStatus
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.GitChange
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.statusLabel
import dev.icode.mobile.ui.AssistantDiffRows
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.SheetIcon
import dev.icode.mobile.ui.copyText

/**
 * What a row of the chat opens (docs/assistant-and-mcp.md): a run of steps, the
 * reasoning, or a compaction's summary. [entry] is the chat's as it is
 * now, so what a step does while its sheet is open shows there. [step] opens a run at that step;
 * [approval] is the question waiting, which its step's page shows and answers; [workspace] is its name, null in no workspace.
 */
@Composable
internal fun AssistantEntrySheet(
    entry: AssistantEntry,
    step: String?,
    approval: AssistantApproval?,
    workspace: String?,
    modifier: Modifier,
    onClose: () -> Unit,
    onDiff: (GitChange) -> Unit,
) {
    when (entry) {
        is AssistantEntry.Steps -> AssistantStepsSheet(entry, step, approval, workspace, modifier, onClose, onDiff)
        is AssistantEntry.Step -> AssistantStepsSheet(AssistantEntry.Steps(entry.key, listOf(entry)), step, approval, workspace, modifier, onClose, onDiff)
        is AssistantEntry.Reasoning -> AssistantReasoningSheet(entry, workspace, modifier, onClose)
        is AssistantEntry.Compacted -> AssistantTextSheet("Chat compacted", "The model goes on from this summary", entry.summary, modifier, onClose)
        // A message opens its actions' sheet; an answer is selectable where it is, and copied under its turn.
        is AssistantEntry.Said, is AssistantEntry.Answer -> Unit
    }
}

/**
 * What a long press on a row of the chat offers, as a sheet (docs/workspaces-and-files.md): for
 * the user's message, Copy, Edit — its words back in the composer ([onEdit]) — Retry when it is the
 * last and nothing answered it, and Select text as its page; for a step about a file, Open in
 * Editor, Show Changes where Git has some, and Copy path.
 */
@Composable
internal fun AssistantActionsSheet(
    entry: AssistantEntry,
    modifier: Modifier,
    onClose: () -> Unit,
    onDiff: (GitChange) -> Unit,
    onEdit: (AssistantEntry.Said) -> Unit,
) {
    when (entry) {
        is AssistantEntry.Said -> MessageSheet(entry, modifier, onClose, onEdit)
        is AssistantEntry.Steps -> entry.steps.singleOrNull()?.let { StepFileSheet(it, modifier, onClose, onDiff) }
        is AssistantEntry.Step -> StepFileSheet(entry, modifier, onClose, onDiff)
        is AssistantEntry.Answer, is AssistantEntry.Reasoning, is AssistantEntry.Compacted -> Unit
    }
}

/** A message's sheet: Copy, Edit, Retry when unanswered, Select text, and Delete. */
@Composable
private fun MessageSheet(entry: AssistantEntry.Said, modifier: Modifier, onClose: () -> Unit, onEdit: (AssistantEntry.Said) -> Unit) {
    val context = LocalContext.current
    val gateway = LocalICodeGateway.current
    val state = LocalICodeSnapshot.current.assistant
    val failed = AssistantRules.unanswered(state) == entry.key
    val pages = rememberSheetPages<MessagePage>(entry.key)
    when (pages.current) {
        null -> IcodeActionSheet(
            title = entry.text.ifBlank { "Attachment only" },
            actions = listOfNotNull(
                IcodeMenuAction("Retry", Icons.Outlined.Refresh, { gateway.dispatch(ICodeIntent.RetryAssistantMessage) }).takeIf { failed },
                IcodeMenuAction("Edit", Icons.Outlined.Edit, { onEdit(entry) }),
                IcodeMenuAction("Copy", Icons.Outlined.ContentCopy, { copyText(context, "Message", entry.text, "Message copied", gateway::dispatch) }).takeIf { entry.text.isNotBlank() },
                IcodeMenuAction("Select text", Icons.Outlined.SelectAll, { pages.open(MessagePage.SelectText) }, opensPage = true).takeIf { entry.text.isNotBlank() },
                IcodeMenuAction("Delete", Icons.Outlined.DeleteOutline, { pages.open(MessagePage.Delete) }, enabled = !state.running, destructive = true, beginsGroup = true, opensPage = true),
            ),
            onClose = onClose,
            modifier = modifier,
            detail = wordCount(entry.text),
            leading = { SheetIcon(Icons.Outlined.ChatBubbleOutline, IcodeColors.Accent) },
        )
        MessagePage.SelectText -> AssistantTextSheet("Select text", null, entry.text, modifier, onClose, pages.back)
        MessagePage.Delete -> IcodeConfirmSheet(
            "Delete this message?",
            if (failed) "Removes this unanswered message from the chat." else "Removes this message and its turn from this chat.",
            "Delete",
            { gateway.dispatch(ICodeIntent.DeleteAssistantMessage(entry.key)); onClose() },
            { pages.back?.invoke() ?: onClose() },
        )
    }
}

private enum class MessagePage { SelectText, Delete }

/** A step's file's sheet, titled with its name and the step: what [fileActions] offers. */
@Composable
private fun StepFileSheet(step: AssistantEntry.Step, modifier: Modifier, onClose: () -> Unit, onDiff: (GitChange) -> Unit) {
    val file = fileActions(step, onDiff) ?: return
    val name = step.call.file.orEmpty().substringAfterLast('/')
    IcodeActionSheet(name, file.all, onClose, modifier, detail = step.call.summary) { SheetIcon(name, folder = false, step.call.file) }
}

/**
 * A run of steps: each on a rail, a tap opening its page in the sheet, ← back. A run of one
 * opens at its step, as one opened from the question waiting does.
 */
@Composable
private fun AssistantStepsSheet(
    entry: AssistantEntry.Steps,
    start: String?,
    approval: AssistantApproval?,
    workspace: String?,
    modifier: Modifier,
    onClose: () -> Unit,
    onDiff: (GitChange) -> Unit,
) {
    // A run of one is its step's page, with nothing to go back to.
    val pages = rememberSheetPages(entry.key, listOfNotNull(start.takeIf { entry.steps.size > 1 }))
    val step = entry.steps.singleOrNull() ?: entry.steps.firstOrNull { it.key == pages.current }
    if (step != null) {
        StepPage(step, approval?.takeIf { it.call.id == step.call.id }, workspace, modifier, onClose, pages.back, onDiff)
        return
    }
    IcodeBottomSheet(
        title = AssistantStepRules.summary(entry.steps),
        onClose = onClose,
        modifier = modifier,
        subtitle = "${entry.steps.size} steps · ${AssistantStepRules.statusLabel(entry.steps)}",
    ) {
        // Rows touching, so the rail runs unbroken from the first to the last.
        Column {
            entry.steps.forEachIndexed { index, each ->
                val (icon, tint) = statusIcon(each.status)
                AssistantOpenRow(
                    icon = icon,
                    tint = tint,
                    label = each.call.summary,
                    status = each.statusLabel(),
                    onOpen = { pages.open(each.key) },
                    mono = each.call.kind == AssistantToolKind.Command,
                    changes = AssistantStepRules.changes(listOf(each)),
                    rail = AssistantRail.of(index, entry.steps.size),
                )
            }
        }
    }
}

/**
 * One step: titled by its tool, with how it went; what it was for; its command or its file;
 * then all it answered — or, while it waits on [approval], all it will do, what it reaches and the
 * answers, as the card's.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepPage(
    step: AssistantEntry.Step,
    approval: AssistantApproval?,
    workspace: String?,
    modifier: Modifier,
    onClose: () -> Unit,
    onBack: (() -> Unit)?,
    onDiff: (GitChange) -> Unit,
) {
    val command = step.call.command
    val file = fileActions(step, onDiff)
    // The tab its command runs in, live while it runs; then what it printed, its own input and output
    // (docs/assistant-and-mcp.md). Typed into, the terminal is the sheet.
    val snapshot = LocalICodeSnapshot.current
    val live = snapshot.assistant.turn?.terminal?.takeIf { it.callId == step.call.id && step.status == AssistantStepStatus.Running }
        ?.session?.takeIf { id -> snapshot.terminal.sessions.any { it.id == id && it.isRunning } }
    // Its questions, while they wait: answered here as on the chat's card.
    val asked = snapshot.assistant.clarification?.takeIf { it.call.id == step.call.id && snapshot.assistant.runningHere }
    val (typing, onFocus) = rememberTyping(step.key, live != null)
    var showCommand by remember(step.key) { mutableStateOf(false) }
    LaunchedEffect(typing) { if (!typing) showCommand = false }
    IcodeBottomSheet(
        title = AssistantToolName.canonical(step.call.known)?.title ?: step.call.known,
        onClose = onClose,
        modifier = modifier,
        subtitle = step.statusLabel(),
        onBack = onBack,
        // While its terminal runs, the page does not scroll, typed into or not: a scroll container is a
        // focus group, and one added or taken away above the terminal would take its focus, and the keyboard's.
        scroll = live == null,
        ground = if (typing) IcodeColors.BackgroundDeep else IcodeColors.Surface,
        // Typed into, the sheet is the terminal: ⓘ shows the command it runs, in place of ×.
        action = if (typing) ({ CommandToggle(showCommand) { showCommand = !showCommand } }) else null,
        edgeToEdge = typing,
        footer = approval?.let { asked -> { ApprovalAnswers(asked, workspace, Modifier.fillMaxWidth()) } },
    ) {
        if (!typing) {
            Text(step.call.summary, style = IcodeType.Body)
            // Beside a live terminal, a long command scrolls in its quarter of what is left.
            command?.let { StepText("Command", it, if (live != null) Modifier.weight(1f, fill = false) else Modifier, bounded = live != null) }
        }
        if (file != null) {
            StepSection("File", trailing = {
                AssistantStepRules.changes(listOf(step))?.let { ChangedLines(it) }
                CopyChip(file.copyPath.onClick)
            }) {
                Text(step.call.file.orEmpty(), style = IcodeType.MonoSmall.copy(color = IcodeColors.TextPrimary))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                    listOfNotNull(file.open, file.changes).forEach { SecondaryButton(it.label, it.onClick, compact = true) }
                }
            }
        }
        step.diff?.let { diff ->
            StepSection("Diff") { AssistantDiffRows(diff, step.call.file) }
        }
        val output = resolvedStepOutput(step, snapshot.codingAgents)
        val printed = step.printed?.takeIf { it.isNotEmpty() }
        when {
            approval != null -> {
                // A command's whole line is its Command already.
                approval.detail.takeIf { it != command }?.let { StepText("What it will do", it) }
                approval.code.forEach { StepCode(step, it) }
                approval.reach?.let { reach ->
                    StepSection("Reaches") { Text(reach.paths.joinToString("\n"), style = IcodeType.MonoSmall) }
                }
                allowInMeaning(approval, workspace)?.let { Text(it, style = IcodeType.Caption.copy(color = IcodeColors.TextMuted)) }
            }
            asked != null -> AssistantQuestionsCard(asked, Modifier)
            live != null -> ChatTerminal(
                live, typing, onFocus, onClose, Modifier.weight(if (typing) 1f else 3f, fill = typing),
                command = command ?: step.call.summary, showCommand = showCommand,
            )
            output != null && printed != null -> StepReplay(printed, output)
            output != null -> StepOutput(step, output)
            else -> Hint(
                when (step.status) {
                    AssistantStepStatus.Running -> "Running…"
                    AssistantStepStatus.Queued, AssistantStepStatus.Asking -> "Not run yet"
                    AssistantStepStatus.Done, AssistantStepStatus.Failed, AssistantStepStatus.Stopped -> "No output"
                },
            )
        }
        ExternalStepDetailAction(step, snapshot.codingAgents, snapshot.assistant.session)
    }
}

/**
 * Text to read and take from: the reasoning, a compaction's summary, a message. Android's
 * own handles and toolbar select and copy any part of it; Copy All takes it whole.
 */
@Composable
internal fun AssistantTextSheet(title: String, subtitle: String?, text: String, modifier: Modifier, onClose: () -> Unit, onBack: (() -> Unit)? = null) {
    val context = LocalContext.current
    val gateway = LocalICodeGateway.current
    IcodeBottomSheet(
        title = title,
        onClose = onClose,
        modifier = modifier,
        subtitle = subtitle,
        onBack = onBack,
        footer = { SecondaryButton("Copy All", { copyText(context, title, text, "Copied", gateway::dispatch) }, Modifier.fillMaxWidth()) },
    ) {
        SelectionContainer { Text(text, style = IcodeType.Body) }
    }
}
