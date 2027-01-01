package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import dev.icode.mobile.designsystem.IcodeActionBar
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeLiquidCard
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeSpinner
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.LiquidTone
import dev.icode.mobile.designsystem.MonoLine
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.domain.GitOperationState
import dev.icode.mobile.domain.GitTransferLabel
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.percentOf
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.TerminalOutputBar
import dev.icode.mobile.ui.TerminalOutputSheet

/**
 * Live progress for fetch, pull and push, rendered with Calm Glass Wash [IcodeLiquidCard] and
 * slide-up [TerminalOutputSheet].
 */
@Composable
fun PullProgressScreen(actions: NavigationActions) {
    val state = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val operation = state.gitOperation
    val running = operation is GitOperationState.Running
    val failure = operation as? GitOperationState.Failed
    var showTerminal by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(operation) {
        if (operation is GitOperationState.Succeeded) actions.back()
    }

    val measured = (operation as? GitOperationState.Running)?.progress
    val phase = failure?.reason ?: measured?.phase ?: waitingLabel(operation)
    val title = headline(operation, state.gitRepository?.remoteName, state.activeBranch)
    val transcript = operation.transcript

    Column(Modifier.fillMaxSize()) {
        IcodeTopBar("Syncing Repository", onBack = actions.back)
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(IcodeSpacing.Gutter),
            verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space4),
        ) {
            IcodeLiquidCard(
                progress = if (failure != null) 1f else operation.fraction,
                tone = when {
                    failure != null -> LiquidTone.Error
                    operation is GitOperationState.Succeeded -> LiquidTone.Done
                    else -> LiquidTone.Accent
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3),
                ) {
                    if (running) IcodeSpinner(size = IcodeSizes.IconSm)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                title,
                                style = IcodeType.Title.copy(color = if (failure != null) IcodeColors.Error else IcodeColors.TextPrimary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                when {
                                    failure != null -> "Failed"
                                    operation.fraction != null -> percentOf(operation.fraction!!)
                                    running -> "…"
                                    else -> ""
                                },
                                style = IcodeType.MonoSmall.copy(color = if (failure != null) IcodeColors.Error else IcodeColors.Accent),
                            )
                        }
                        MonoLine(phase, color = IcodeColors.TextSecondary, style = IcodeType.MonoSmall, maxLines = 3)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
        }
        TerminalOutputBar(
            liveLine = transcript.lastOrNull() ?: phase,
            onClick = { showTerminal = true },
            label = if (failure != null) "Logs" else "Output",
            error = failure != null,
        )
        IcodeActionBar(title = null) {
            SecondaryButton(if (running) "Run in Background" else "Close", actions.back)
            if (running) PrimaryButton("Downloads", { actions.navigate(Route.Downloads) })
        }
    }

    if (showTerminal) {
        val logLines = transcript.ifEmpty { listOf(phase) }
        TerminalOutputSheet(
            title = title,
            words = phase,
            lines = logLines,
            onClose = { showTerminal = false },
            tone = if (failure != null) IcodeTone.Error else IcodeTone.Neutral,
            fraction = if (failure != null) 1f else operation.fraction,
            onOpenTerminal = if (state.runtimeHealthy) {
                { gateway.dispatch(ICodeIntent.OpenOutputInTerminal("git", title, logLines)) }
            } else {
                null
            },
        )
    }
}

private fun headline(operation: GitOperationState, remote: String?, branch: String): String {
    val target = listOfNotNull(remote, branch.ifBlank { null }).joinToString(" ")
    return when (operation) {
        is GitOperationState.Running -> if (operation.label == GitTransferLabel.COMMITTING) operation.label else "${operation.label} $target".trim()
        is GitOperationState.Succeeded -> "${operation.label} complete"
        is GitOperationState.Failed -> "${operation.label} failed"
        is GitOperationState.Cancelled -> "${operation.label} cancelled"
        GitOperationState.Idle -> "Nothing in progress"
    }
}

private fun waitingLabel(operation: GitOperationState): String = when (operation) {
    is GitOperationState.Running -> if (operation.label == GitTransferLabel.COMMITTING) "Writing the commit…" else "Contacting the remote…"
    is GitOperationState.Succeeded -> "Done"
    is GitOperationState.Failed, is GitOperationState.Cancelled -> "Stopped"
    GitOperationState.Idle -> ""
}
