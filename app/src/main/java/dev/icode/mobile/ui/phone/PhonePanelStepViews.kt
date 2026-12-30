package dev.icode.mobile.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Difference
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSpinner
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.LocalCodeTextScale
import dev.icode.mobile.designsystem.scaledBy
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantPlace
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantStepRules
import dev.icode.mobile.domain.AssistantStepStatus
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.LineChanges
import dev.icode.mobile.domain.WorkspaceRuntimePath
import dev.icode.mobile.domain.phone.FloatingPanelRoute
import dev.icode.mobile.domain.phone.PanelMenuTarget
import dev.icode.mobile.domain.statusLabel
import dev.icode.mobile.ui.copyText
import java.io.File

/**
 * Inline rail page listing every step in a multi-step run (`FloatingPanelRoute.StepsRun`).
 * Rows touch vertically so the rail runs unbroken; tap drills into [InlineStepDetailView],
 * hold opens [PanelMenuTarget.Step].
 */
@Composable
internal fun InlineStepsRunView(
    entry: AssistantEntry.Steps,
    state: AssistantState,
    snapshot: ICodeSnapshot,
    presence: PhonePresence,
    maxListHeight: Dp,
    onBack: () -> Unit,
) {
    val summary = humanizeStepsSummary(entry.steps).ifBlank { AssistantStepRules.summary(entry.steps) }
    val statusWord = AssistantStepRules.statusLabel(entry.steps)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        InlineSubHeader(summary, "${entry.steps.size} steps · $statusWord", onBack = onBack)
        Column(Modifier.fillMaxWidth().heightIn(max = maxListHeight).verticalScroll(rememberScrollState())) {
            entry.steps.forEachIndexed { index, step ->
                FloatingStepRailRow(
                    step = step,
                    before = index > 0,
                    after = index < entry.steps.lastIndex,
                    live = liveStepTerminalId(state, snapshot, step) != null,
                    onTap = { presence.pushRoute(FloatingPanelRoute.StepDetail(entry.key, step.key)) },
                    onHold = { presence.openMenu(PanelMenuTarget.Step(entry.key, step.key)) },
                )
            }
        }
    }
}

/**
 * Inline detail page for a single step (`FloatingPanelRoute.StepDetail`): command, file actions
 * (Open in Editor / Show Changes / Copy path), live terminal link, and selectable output.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InlineStepDetailView(
    step: AssistantEntry.Step,
    state: AssistantState,
    snapshot: ICodeSnapshot,
    maxListHeight: Dp,
    actions: PanelActions,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val title = AssistantToolName.canonical(step.call.known)?.title ?: humanizePhoneText(step.call.known)
    val workspace = state.workspace
    val relFile = step.call.file?.takeIf { it != "." }
    val fileLocation = if (workspace != null && relFile != null) File(workspace, relFile).path else null
    val gitChange = fileLocation?.let { AssistantRules.gitChangeOf(it, snapshot.gitRepository, snapshot.gitChanges) }
    val liveSessionId = liveStepTerminalId(state, snapshot, step)
    val liveTitle = liveSessionId?.let { id -> snapshot.terminal.sessions.firstOrNull { it.id == id }?.title }
    val changes = AssistantStepRules.changes(listOf(step))

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        InlineSubHeader(title, step.statusLabel(), onBack = onBack)
        FloatingPinchSurface(Modifier.fillMaxWidth()) {
            val scale = LocalCodeTextScale.current
            val mono = IcodeType.MonoSmall.scaledBy(scale)
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = maxListHeight).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(humanizePhoneText(step.call.summary), style = floatingText(15f * scale, lineHeightRatio = 1.45f))

                step.call.command?.takeIf { it.isNotBlank() }?.let { command ->
                    DetailSectionCard("COMMAND", actionLabel = "Copy", onAction = { copyText(context, "Command", command, "Command copied", actions.dispatch) }) {
                        SelectionContainer { Text(command, style = mono.copy(color = IcodeColors.TextPrimary)) }
                    }
                }

                if (relFile != null && fileLocation != null && workspace != null) {
                    val runtimePath = WorkspaceRuntimePath.within(workspace, WorkspaceRuntimePath.of(AssistantPlace.name(workspace)), fileLocation)
                    DetailSectionCard("FILE", badge = changes, actionLabel = "Copy path", onAction = { copyText(context, "Path", runtimePath, "Path copied", actions.dispatch) }) {
                        Text(relFile, style = mono.copy(color = IcodeColors.TextPrimary))
                        FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            DetailPillChip(Icons.Outlined.Description, "Open in Editor") { actions.openFileInEditor(fileLocation) }
                            if (gitChange != null) DetailPillChip(Icons.Outlined.Difference, "Show Changes") { actions.openDiffInICode(gitChange) }
                        }
                    }
                }

                if (liveSessionId != null) {
                    LiveTerminalLinkCard(liveTitle) { actions.openTerminalSession(liveSessionId) }
                }

                val output = step.output?.takeIf { it.isNotBlank() } ?: step.printed?.takeIf { it.isNotBlank() }
                if (output != null) {
                    val shown = if (output.length > MAX_INLINE_OUTPUT) output.take(MAX_INLINE_OUTPUT) + "\n… (use Copy for full output)" else output
                    DetailSectionCard("OUTPUT", actionLabel = "Copy", onAction = { copyText(context, "Output", output, "Output copied", actions.dispatch) }) {
                        SelectionContainer { Text(shown, style = mono.copy(color = IcodeColors.TextSecondary)) }
                    }
                } else if (liveSessionId == null) {
                    val hint = when (step.status) {
                        AssistantStepStatus.Running -> "Running…"
                        AssistantStepStatus.Queued, AssistantStepStatus.Asking -> "Not run yet"
                        AssistantStepStatus.Done, AssistantStepStatus.Failed -> "No output"
                    }
                    Text(hint, style = floatingText(13f * scale, color = IcodeColors.TextMuted), modifier = Modifier.padding(vertical = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun LiveTerminalLinkCard(liveTitle: String?, onOpen: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(IcodeColors.Accent.copy(alpha = 0.12f))
            .border(1.dp, IcodeColors.Accent.copy(alpha = 0.32f), RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onOpen).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Outlined.Terminal, contentDescription = null, tint = IcodeColors.Accent, modifier = Modifier.size(18.dp))
        Column(Modifier.weight(1f)) {
            Text("Live terminal running", style = floatingText(13.5f, FontWeight.SemiBold, color = IcodeColors.Accent))
            if (!liveTitle.isNullOrBlank()) Text(liveTitle, style = floatingText(12f, color = IcodeColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Outlined.OpenInNew, contentDescription = "Open Terminal", tint = IcodeColors.Accent, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun FloatingStepRailRow(step: AssistantEntry.Step, before: Boolean, after: Boolean, live: Boolean, onTap: () -> Unit, onHold: () -> Unit) {
    val changes = AssistantStepRules.changes(listOf(step))
    val mono = step.call.kind == AssistantToolKind.Command
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).height(IntrinsicSize.Min).clip(RoundedCornerShape(12.dp))
            .floatingRowGesture(onTap = onTap, onHold = onHold, tapLabel = "Inspect step", holdLabel = "Step options").padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.fillMaxHeight().width(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            RailSegment(before)
            StepStatusBadge(step.status)
            RailSegment(after)
        }
        Column(Modifier.weight(1f).padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = humanizePhoneText(step.call.summary),
                style = if (mono) IcodeType.MonoSmall.copy(color = IcodeColors.TextPrimary) else floatingText(14.5f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            step.call.file?.takeIf { it != "." && !step.call.summary.contains(it) }?.let { file ->
                Text(file, style = IcodeType.MonoSmall.copy(color = IcodeColors.TextMuted), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (live) Text("LIVE", style = floatingText(11f, FontWeight.SemiBold, color = IcodeColors.Accent))
        changes?.let { FloatingLineChanges(it) }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = IcodeColors.TextMuted, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun ColumnScope.RailSegment(shown: Boolean) {
    Box(Modifier.weight(1f).width(1.5.dp).then(if (shown) Modifier.background(IcodeColors.Outline) else Modifier))
}

@Composable
private fun StepStatusBadge(status: AssistantStepStatus) {
    when (status) {
        AssistantStepStatus.Running, AssistantStepStatus.Asking -> Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
            IcodeSpinner(Modifier.size(12.dp), size = null, color = IcodeColors.Accent, strokeWidth = 2.dp)
        }
        AssistantStepStatus.Failed -> Icon(Icons.Outlined.Close, null, tint = IcodeColors.Error, modifier = Modifier.size(15.dp))
        AssistantStepStatus.Queued -> Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(IcodeColors.TextMuted))
        }
        AssistantStepStatus.Done -> Icon(Icons.Outlined.Check, null, tint = IcodeColors.Green, modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun DetailSectionCard(label: String, badge: LineChanges? = null, actionLabel: String? = null, onAction: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_SUBTLE))
            .border(1.dp, IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_HAIRLINE), RoundedCornerShape(14.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = floatingText(11f, FontWeight.SemiBold, color = IcodeColors.TextMuted), modifier = Modifier.weight(1f))
            badge?.let { FloatingLineChanges(it) }
            if (actionLabel != null && onAction != null) {
                Row(
                    modifier = Modifier.clip(IcodeShapes.Pill).clickable(role = Role.Button, onClick = onAction).padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Outlined.ContentCopy, null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(13.dp))
                    Text(actionLabel, style = floatingText(12f, FontWeight.Medium, color = IcodeColors.TextSecondary))
                }
            }
        }
        content()
    }
}

@Composable
private fun DetailPillChip(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.height(34.dp).clip(IcodeShapes.Pill)
            .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_PILL))
            .border(1.dp, IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_CHIP), IcodeShapes.Pill)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, tint = IcodeColors.TextPrimary, modifier = Modifier.size(15.dp))
        Text(label, style = floatingText(13f, FontWeight.Medium))
    }
}

private const val MAX_INLINE_OUTPUT = 6000
