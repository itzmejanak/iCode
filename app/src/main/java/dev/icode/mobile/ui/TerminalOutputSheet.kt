package dev.icode.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.EdgeLine
import dev.icode.mobile.designsystem.IcodeBarItem
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeModalSheet
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTerminalSheet
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.ui.terminal.TerminalReplay
import dev.icode.mobile.ui.terminal.TerminalSessionSource
import dev.icode.mobile.ui.terminal.rememberTerminalZoom

/**
 * Compact edge-to-edge bottom trigger bar styled like iCode's terminal (`BackgroundDeep`).
 * Displays the live latest output line; tapping opens [TerminalOutputSheet].
 */
@Composable
fun TerminalOutputBar(
    liveLine: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Terminal",
    error: Boolean = false,
) {
    Column(modifier.fillMaxWidth().background(IcodeColors.BackgroundDeep)) {
        EdgeLine()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IcodeSizes.TerminalTriggerBar)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = IcodeSpacing.Gutter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
        ) {
            Text(
                "\$_",
                style = IcodeType.MonoSmall.copy(color = if (error) IcodeColors.Error else IcodeColors.Accent),
            )
            Text(
                liveLine.ifBlank { "Waiting for output…" },
                style = IcodeType.MonoSmall.copy(color = IcodeColors.TextSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro),
            ) {
                Text(label, style = IcodeType.MonoSmall.copy(color = IcodeColors.Accent))
                Icon(
                    Icons.Outlined.KeyboardArrowUp,
                    contentDescription = "Open terminal output",
                    tint = IcodeColors.Accent,
                    modifier = Modifier.size(IcodeSizes.IconSm),
                )
            }
        }
    }
}

/**
 * What runs, in the one terminal sheet ([IcodeTerminalSheet]): its [lines] in the real terminal ([TerminalReplay]), which
 * keeps its colours and can be zoomed, and Copy in the bar. [words] says how it stands, [fraction] how far it is.
 */
@Composable
fun TerminalOutputSheet(
    title: String,
    words: String,
    lines: List<String>,
    onClose: () -> Unit,
    tone: IcodeTone = IcodeTone.Neutral,
    fraction: Float? = null,
    onOpenTerminal: (() -> Unit)? = null,
) {
    val gateway = LocalICodeGateway.current
    val context = LocalContext.current
    val settings = LocalWorkspacePreferences.current.terminal
    val zoom = rememberTerminalZoom()
    val shown = lines.ifEmpty { listOf("Waiting for output…") }
    IcodeModalSheet(onClose) {
        IcodeTerminalSheet(
            title, words, onClose, Modifier.align(Alignment.BottomCenter).navigationBarsPadding(), tone, fraction, onOpenTerminal,
            bar = { IcodeBarItem("Copy", "Copy the output", { copyText(context, title, lines.joinToString("\n"), "The output", gateway::dispatch) }, strong = true, enabled = lines.isNotEmpty()) },
        ) {
            if (LocalTerminalSessions.current !== TerminalSessionSource.None) {
                TerminalReplay(
                    printed = shown.joinToString("\r\n"),
                    settings = settings,
                    fontScale = zoom.fontScale,
                    onScale = zoom.onScale,
                    onUrl = { gateway.dispatch(ICodeIntent.OpenExternalUrl(it)) },
                    onFits = { _, _ -> },
                    modifier = Modifier.fillMaxSize().padding(vertical = IcodeSpacing.Space2),
                )
            } else {
                SelectionContainer {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = IcodeKit.Edge, vertical = IcodeKit.RowGap),
                        verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro),
                    ) { shown.forEach { Text(it, style = IcodeType.Mono) } }
                }
            }
        }
    }
}
