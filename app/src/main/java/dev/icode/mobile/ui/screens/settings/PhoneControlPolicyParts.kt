package dev.icode.mobile.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.PermMedia
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.IcodeCard
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.StatusLabel
import dev.icode.mobile.domain.RelativeTime
import dev.icode.mobile.domain.phone.ControlTier
import dev.icode.mobile.domain.phone.PhoneAuditEntry
import dev.icode.mobile.domain.phone.PhonePolicyCategory

/** Redacted execution and verification log shown on the Activity tab of [PhoneControlPolicyScreen]. */
@Composable
internal fun ActivityTabContent(entries: List<PhoneAuditEntry>) {
    if (entries.isEmpty()) {
        Text("No phone-control actions recorded in this session.", style = IcodeType.Caption.copy(color = IcodeColors.TextMuted))
        return
    }
    entries.forEach { entry ->
        val outcomeColor = when (entry.outcome) {
            "ok" -> IcodeColors.Green
            "interrupted" -> IcodeColors.Amber
            "blocked", "failed" -> IcodeColors.Error
            else -> IcodeColors.TextSecondary
        }
        IcodeCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
                ) {
                    Text(
                        entry.target.ifBlank { entry.tool },
                        style = IcodeType.Body.copy(fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    StatusLabel(entry.outcome.uppercase(), outcomeColor)
                }
                val meta = listOfNotNull(
                    entry.layer.label,
                    entry.tool,
                    entry.tier.label,
                    entry.verification.label,
                    RelativeTime.since(entry.timestampMs),
                ).joinToString(" · ")
                Text(meta, style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary))
                if (entry.detail.isNotBlank()) {
                    Text(entry.detail, style = IcodeType.Caption.copy(color = IcodeColors.TextMuted))
                }
            }
        }
    }
}

@Composable
internal fun tierColor(tier: ControlTier): Color = when (tier) {
    ControlTier.Free -> IcodeColors.TextSecondary
    ControlTier.Notify -> IcodeColors.Green
    ControlTier.Confirm -> IcodeColors.Amber
    ControlTier.Never -> IcodeColors.Error
}

@Composable
internal fun tierBorder(tier: ControlTier): Color = when (tier) {
    ControlTier.Free -> IcodeColors.Outline
    ControlTier.Notify -> IcodeColors.Green
    ControlTier.Confirm -> IcodeColors.Amber
    ControlTier.Never -> IcodeColors.Error
}

internal fun categoryIcon(category: PhonePolicyCategory): ImageVector = when (category) {
    PhonePolicyCategory.UiObservation -> Icons.Outlined.Visibility
    PhonePolicyCategory.UiInteraction -> Icons.Outlined.TouchApp
    PhonePolicyCategory.ForegroundQuery -> Icons.Outlined.Layers
    PhonePolicyCategory.AppLaunch -> Icons.Outlined.OpenInNew
    PhonePolicyCategory.IntentLaunch -> Icons.Outlined.Share
    PhonePolicyCategory.DeviceSettings -> Icons.Outlined.Tune
    PhonePolicyCategory.PackageCatalog -> Icons.Outlined.Apps
    PhonePolicyCategory.PackageManagement -> Icons.Outlined.Inventory2
    PhonePolicyCategory.ClipboardRead -> Icons.Outlined.ContentPaste
    PhonePolicyCategory.ClipboardWrite -> Icons.Outlined.EditNote
    PhonePolicyCategory.Notifications -> Icons.Outlined.NotificationsNone
    PhonePolicyCategory.MediaFiles -> Icons.Outlined.PermMedia
}
