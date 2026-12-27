package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import dev.icode.mobile.designsystem.Divider
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeDropdownMenu
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.ContextBudgetRules
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot

/**
 * How full the model's context is — "84k / 200k" — for the active agent session only.
 * The ring turns amber at the harness's compaction threshold; tapping opens its breakdown and Compact.
 */
@Composable
internal fun ContextMeter(state: AssistantState) {
    val gateway = LocalICodeGateway.current
    val snapshot = LocalICodeSnapshot.current
    val model = remember(state, snapshot.codingAgents, snapshot.agentPolicy) {
        ContextBudgetRules.meter(state, snapshot.codingAgents, snapshot.agentPolicy)
    }
    var open by remember { mutableStateOf(false) }
    val canCompact = model.canCompact && state.messages.isNotEmpty() && !state.running
    val compactColor = if (canCompact) IcodeColors.TextPrimary else IcodeColors.TextMuted
    Box {
        Row(
            Modifier.minimumInteractiveComponentSize().clip(IcodeShapes.Small).clickable(onClickLabel = "Context") { open = true }
                .padding(horizontal = IcodeSpacing.Space1),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
        ) {
            if (model.window != null && model.share != null) {
                CircularProgressIndicator(
                    progress = { model.share },
                    modifier = Modifier.size(IcodeSizes.IconSm),
                    color = if (model.warning) IcodeColors.Amber else IcodeColors.Accent,
                    trackColor = IcodeColors.SurfaceTrack,
                    strokeWidth = IcodeSpacing.Micro,
                )
            }
            Text(
                model.label,
                style = IcodeType.Caption.copy(color = if (model.warning) IcodeColors.Amber else IcodeColors.TextMuted),
                maxLines = 1,
            )
        }
        IcodeDropdownMenu(expanded = open, onDismiss = { open = false }, modifier = Modifier.width(IcodeSizes.MenuWidth)) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = IcodeSpacing.Space3, vertical = IcodeSpacing.Space2),
                verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(model.label, style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
                    model.percentText?.let { pct ->
                        Text(
                            pct,
                            style = IcodeType.Caption.copy(color = if (model.warning) IcodeColors.Amber else IcodeColors.TextSecondary),
                            maxLines = 1,
                        )
                    }
                }
                model.thresholdLine?.let { Text(it, style = IcodeType.Caption.copy(color = IcodeColors.TextMuted), maxLines = 1) }
                model.sessionTotalLabel?.let { Text(it, style = IcodeType.Caption.copy(color = IcodeColors.TextMuted), maxLines = 1) }
            }
            Divider()
            DropdownMenuItem(
                text = { Text("Compact Chat", style = IcodeType.Body.copy(color = compactColor)) },
                leadingIcon = { Icon(Icons.Outlined.Compress, contentDescription = null, tint = compactColor, modifier = Modifier.size(IcodeSizes.IconMd)) },
                enabled = canCompact,
                contentPadding = PaddingValues(horizontal = IcodeSpacing.Space3),
                onClick = {
                    open = false
                    gateway.dispatch(ICodeIntent.CompactAssistantChat)
                },
            )
        }
    }
}
