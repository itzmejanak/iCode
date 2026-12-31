package dev.icode.mobile.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MobileOff
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeJob
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.domain.AssistantPause
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.voice.VoiceTrouble

/**
 * Option B (Final Selected Design, Issue #73): Asking-style permission card in the open panel, matching
 * iCode's Approval / Clarification card language.
 */
@Composable
internal fun FloatingPermissionCard(
    permission: SystemPermission,
    detail: String? = null,
    onAllow: () -> Unit,
    onNotNow: () -> Unit,
) = NeededCard(permissionIcon(permission), permissionTitle(permission), buildPermissionBody(permission, detail), "Allow", onAllow, onNotNow)

/** Phone control is off where the screen is needed, for [why]: the same card, and it is turned on from here. */
@Composable
internal fun PhoneControlCard(why: String, onTurnOn: () -> Unit, onNotNow: () -> Unit) {
    val asks = AssistantPause.Kind.PhoneControl
    NeededCard(Icons.Outlined.MobileOff, asks.question, why, asks.proceed, onTurnOn, onNotNow)
}

@Composable
private fun NeededCard(icon: ImageVector, title: String, body: String, proceed: String, onProceed: () -> Unit, onNotNow: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(IcodeColors.Surface)
            .border(1.dp, IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_HAIRLINE), CardShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(BadgeShape)
                    .background(IcodeColors.AccentFill.copy(alpha = BADGE_ALPHA)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = IcodeColors.Accent, modifier = Modifier.size(18.dp))
            }
            Text(
                text = title,
                style = floatingText(15f, FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = body,
            style = floatingText(13.5f, color = IcodeColors.TextSecondary, lineHeightRatio = 1.42f),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedPillButton("Not now", Modifier.weight(1f), height = 42.dp, fontSizeSp = 14f, onClick = onNotNow)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
                    .clip(IcodeShapes.Pill)
                    .background(IcodeColors.AccentFill)
                    .clickable(role = Role.Button, onClick = onProceed),
                contentAlignment = Alignment.Center,
            ) {
                Text(proceed, style = floatingText(14f, FontWeight.SemiBold, color = IcodeColors.OnAccent), maxLines = 1)
            }
        }
    }
}

/**
 * Renders the card of a missing permission or of phone control, the passive inline amber hint, or why voice failed,
 * above the floating composer, never dead-ending to a Settings instruction (#73).
 */
@Composable
internal fun FloatingComposerNotice(
    permissionPrompt: SystemPermission?,
    phonePrompt: Boolean,
    inlineHint: String?,
    trouble: VoiceTrouble?,
    actions: PanelActions,
) {
    when {
        phonePrompt -> PhoneControlCard("Turn it on to add this screen.", onTurnOn = actions.turnOnPhone, onNotNow = actions.dismissPermission)
        permissionPrompt != null -> FloatingPermissionCard(
            permission = permissionPrompt,
            onAllow = { actions.allow(permissionPrompt) },
            onNotNow = actions.dismissPermission,
        )
        inlineHint != null -> Text(
            text = inlineHint,
            style = floatingText(13f, color = IcodeColors.Amber),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        trouble != null -> IcodeJob(Icons.Outlined.Mic, trouble.title, trouble.words, 1f, tone = IcodeTone.Error) {
            trouble.help?.let { IcodeButton(it.label, { actions.helpVoice(trouble, false) }, mini = true) }
        }
    }
}

internal fun permissionTitle(permission: SystemPermission): String = when (permission) {
    SystemPermission.Microphone -> "Microphone access needed"
    SystemPermission.Storage -> "All Files Access needed"
    SystemPermission.InstallApps -> "Install apps access needed"
    SystemPermission.Notifications -> "Notifications access needed"
    SystemPermission.Battery -> "Background runs access needed"
}

private fun buildPermissionBody(permission: SystemPermission, detail: String?): String {
    val base = detail?.trim()?.takeIf { it.isNotEmpty() } ?: when (permission) {
        SystemPermission.Microphone -> "Allow to speak or use Live Voice here."
        SystemPermission.Storage -> "Needed to read or edit files on phone storage."
        SystemPermission.InstallApps -> "Allow iCode to install the APK it builds."
        SystemPermission.Notifications -> "Allow notifications so running work stays reachable."
        SystemPermission.Battery -> "Allow background runs so long work is not paused."
    }
    val punctuated = if (base.endsWith('.') || base.endsWith('!') || base.endsWith('?')) base else "$base."
    return "$punctuated Android will return you right here once you answer."
}

private fun permissionIcon(permission: SystemPermission): ImageVector = when (permission) {
    SystemPermission.Microphone -> Icons.Outlined.Mic
    SystemPermission.Storage -> Icons.Outlined.FolderOpen
    SystemPermission.InstallApps -> Icons.Outlined.SystemUpdate
    SystemPermission.Notifications -> Icons.Outlined.Notifications
    SystemPermission.Battery -> Icons.Outlined.BatteryChargingFull
}

private val CardShape = RoundedCornerShape(18.dp)
private val BadgeShape = RoundedCornerShape(10.dp)
private const val BADGE_ALPHA = 0.14f
