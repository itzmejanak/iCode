package dev.icode.mobile.ui.screens.entry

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
import androidx.compose.runtime.remember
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
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.MonoLine
import dev.icode.mobile.designsystem.PrimaryButton
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.domain.GitOperationState
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.WorkspaceRuntimePath
import dev.icode.mobile.domain.percentOf
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.TerminalOutputBar
import dev.icode.mobile.ui.TerminalOutputSheet

/** Clone progress with Calm Glass Wash liquid card and slide-up Terminal Output Sheet. */
@Composable
fun CloneProgressScreen(actions: NavigationActions) {
    val state = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val operation = state.gitOperation
    LaunchedEffect(actions.captureMode, operation) {
        if (actions.captureMode) return@LaunchedEffect
        when (operation) {
            is GitOperationState.Succeeded -> actions.replace(Route.WorkspaceExplorer)
            is GitOperationState.Failed, is GitOperationState.Cancelled -> actions.back()
            else -> Unit
        }
    }
    var cancelling by remember { mutableStateOf(false) }
    var showTerminal by rememberSaveable { mutableStateOf(false) }
    val running = operation as? GitOperationState.Running
    val phase = running?.progress?.phase ?: "Starting git clone…"
    val transcript = operation.transcript

    Column(Modifier.fillMaxSize()) {
        IcodeTopBar(
            title = "Cloning ${state.cloneName}".trim(),
            subtitle = WorkspaceRuntimePath.of(state.cloneName),
            onBack = actions.back,
        )
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(IcodeSpacing.Gutter),
            verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space4),
        ) {
            IcodeLiquidCard(
                progress = operation.fraction,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3),
                ) {
                    IcodeSpinner(size = IcodeSizes.IconSm)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(state.cloneName.ifBlank { "Repository" }, style = IcodeType.Title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(operation.fraction?.let(::percentOf) ?: "…", style = IcodeType.MonoSmall.copy(color = IcodeColors.Accent))
                        }
                        MonoLine(phase, color = IcodeColors.TextSecondary, style = IcodeType.MonoSmall, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
        }
        TerminalOutputBar(
            liveLine = transcript.lastOrNull() ?: phase,
            onClick = { showTerminal = true },
            label = "Output",
        )
        IcodeActionBar(title = null) {
            SecondaryButton(
                "Cancel",
                {
                    if (operation is GitOperationState.Running) {
                        cancelling = true
                        gateway.dispatch(ICodeIntent.CancelGitTransfer)
                    } else {
                        actions.back()
                    }
                },
                busy = cancelling,
            )
            PrimaryButton("Downloads", { actions.navigate(Route.Downloads) })
        }
    }

    if (showTerminal) {
        val logLines = transcript.ifEmpty { listOf("Starting git clone…") }
        val sheetTitle = "Clone ${state.cloneName}".trim()
        TerminalOutputSheet(
            title = sheetTitle,
            words = phase,
            lines = logLines,
            onClose = { showTerminal = false },
            fraction = operation.fraction,
            onOpenTerminal = if (state.runtimeHealthy) {
                { gateway.dispatch(ICodeIntent.OpenOutputInTerminal("git", sheetTitle, logLines)) }
            } else {
                null
            },
        )
    }
}
