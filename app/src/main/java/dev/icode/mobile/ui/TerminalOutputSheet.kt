package dev.icode.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.EdgeLine
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeModalSheet
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.SettingLimits
import dev.icode.mobile.ui.terminal.TerminalReplay
import dev.icode.mobile.ui.terminal.TerminalSessionSource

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
 * Edge-to-edge modal Terminal Output Sheet styled in [IcodeColors.BackgroundDeep] and backed by
 * [TerminalReplay] (Termux's real [com.termux.view.TerminalView]).
 *
 * Includes a clean accent-colored Terminal icon action beside Close to jump straight to full
 * Terminal (when [onOpenTerminal] is provided).
 */
@Composable
fun TerminalOutputSheet(
    title: String,
    subtitle: String,
    lines: List<String>,
    onClose: () -> Unit,
    onOpenTerminal: (() -> Unit)? = null,
) {
    val gateway = LocalICodeGateway.current
    val settings = LocalWorkspacePreferences.current.terminal
    val sessions = LocalTerminalSessions.current
    var fontScale by rememberSaveable { mutableFloatStateOf(1f) }
    val printed = lines.ifEmpty { listOf("Waiting for output…") }.joinToString("\r\n")

    IcodeModalSheet(onClose = onClose) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clip(IcodeShapes.Sheet)
                .background(IcodeColors.BackgroundDeep)
                .navigationBarsPadding(),
        ) {
            // Subtle drag handle
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = IcodeSpacing.Space2, bottom = IcodeSpacing.Space1),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .width(IcodeSizes.MarkSm)
                        .height(IcodeSpacing.Space1)
                        .clip(IcodeShapes.Pill)
                        .background(IcodeColors.Outline),
                )
            }

            // Header: $_ glyph + single-line title/subtitle + accent Terminal icon + Close
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = IcodeSpacing.Gutter, end = IcodeSpacing.Space1, bottom = IcodeSpacing.Space2),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
            ) {
                Text("\$_", style = IcodeType.MonoSmall.copy(color = IcodeColors.Accent))
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = IcodeType.MonoSmall.copy(color = IcodeColors.TextPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle.isNotBlank()) {
                        Text(
                            subtitle,
                            style = IcodeType.Caption,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (onOpenTerminal != null) {
                    IconButton(onClick = {
                        onClose()
                        onOpenTerminal()
                    }) {
                        Icon(
                            Icons.Outlined.Terminal,
                            contentDescription = "Open in Terminal",
                            tint = IcodeColors.Accent,
                            modifier = Modifier.size(IcodeSizes.IconMd),
                        )
                    }
                }
                IconButton(onClick = onClose) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = "Close output",
                        tint = IcodeColors.TextSecondary,
                        modifier = Modifier.size(IcodeSizes.IconMd),
                    )
                }
            }
            EdgeLine()

            // Real Termux terminal output surface (NOT a rounded card)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IcodeSizes.TerminalSheetHeight)
                    .background(IcodeColors.BackgroundDeep),
            ) {
                if (sessions !== TerminalSessionSource.None) {
                    TerminalReplay(
                        printed = printed,
                        settings = settings,
                        fontScale = SettingLimits.zoomScale(fontScale, settings.fontSizeSp),
                        onScale = { fontScale = SettingLimits.zoomScale(fontScale * it, settings.fontSizeSp) },
                        onUrl = { gateway.dispatch(ICodeIntent.OpenExternalUrl(it)) },
                        onFits = { _, _ -> },
                        modifier = Modifier.fillMaxSize().padding(vertical = IcodeSpacing.Space2),
                    )
                } else {
                    SelectionContainer {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(IcodeSpacing.Gutter),
                            verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
                        ) {
                            lines.ifEmpty { listOf("Waiting for output…") }.forEach { line ->
                                Text(line, style = IcodeType.MonoSmall.copy(color = IcodeColors.TextSecondary))
                            }
                        }
                    }
                }
            }
        }
    }
}
