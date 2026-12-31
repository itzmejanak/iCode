package dev.icode.mobile.ui.phone

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.MobileOff
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.ChoiceNote
import dev.icode.mobile.designsystem.IcodeChoiceRow
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.ui.LocalICodeSnapshot

/**
 * State 4: Inline Add (+) tray expanding directly inside the bottom sheet below the composer.
 * Contains 3 attach tiles (This screen, Photo, File) and a 2-row action card
 * (Permissions + the chat on its page). While phone control is off, This screen says so and asks for it.
 */
@Composable
internal fun InlineAddTray(
    state: AssistantState,
    inICode: Boolean,
    actions: PanelActions,
    onScreenOff: () -> Unit,
    onClose: () -> Unit,
) {
    var pickingPermission by remember { mutableStateOf(false) }
    val tileFill = IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.TINT_TILE)
    val dividerColor = IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_HAIRLINE)
    val softIcon = iconButtonTint()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val screen = actions.pickers.screen
            AddTile(
                icon = if (screen != null) Icons.Outlined.Smartphone else Icons.Outlined.MobileOff,
                label = "This screen",
                iconTint = if (screen != null) IcodeColors.Accent else IcodeColors.TextSecondary,
                fill = tileFill,
                modifier = Modifier.weight(1f),
                off = screen == null,
                onClick = {
                    onClose()
                    if (screen != null) screen() else onScreenOff()
                },
            )
            AddTile(
                icon = Icons.Outlined.PhotoLibrary,
                label = "Photo",
                iconTint = softIcon,
                fill = tileFill,
                modifier = Modifier.weight(1f),
                onClick = {
                    onClose()
                    actions.pickers.photos()
                },
            )
            AddTile(
                icon = Icons.Outlined.Description,
                label = "File",
                iconTint = softIcon,
                fill = tileFill,
                modifier = Modifier.weight(1f),
                onClick = {
                    onClose()
                    actions.pickers.files()
                },
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(PhonePanelTokens.TileShape)
                .background(tileFill),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clickable(role = Role.Button) { pickingPermission = !pickingPermission }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(Icons.Outlined.Shield, contentDescription = null, tint = softIcon, modifier = Modifier.size(IcodeSizes.IconLg))
                Text(
                    text = "Permissions",
                    style = floatingText(15f, FontWeight.Medium),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = state.permission.label,
                    style = floatingText(14f, color = IcodeColors.TextSecondary),
                )
                Icon(
                    if (pickingPermission) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = IcodeColors.TextSecondary,
                    modifier = Modifier.size(IcodeSizes.IconSm),
                )
            }

            if (pickingPermission) {
                PermissionChoices(state, actions) { pickingPermission = false }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(1.dp)
                    .background(dividerColor),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clickable(role = Role.Button) {
                        onClose()
                        actions.openInICode()
                    }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, tint = softIcon, modifier = Modifier.size(IcodeSizes.IconLg))
                Text(
                    text = if (inICode) "Open on the chat page" else "Open this chat in iCode",
                    style = floatingText(15f, FontWeight.Medium),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PermissionChoices(state: AssistantState, actions: PanelActions, onChosen: () -> Unit) {
    val note = LocalICodeSnapshot.current.codingAgents.activeAgent?.accessNote
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AssistantPermission.entries.forEach { option ->
            IcodeChoiceRow(
                option.label, option.meaning(state.workspace != null), option == state.permission,
                onClick = { actions.dispatch(ICodeIntent.SetAssistantPermission(option)); onChosen() },
                shape = RoundedCornerShape(12.dp),
                labelStyle = floatingText(14f, FontWeight.Medium),
                descriptionStyle = floatingText(12f, color = IcodeColors.TextSecondary),
            )
        }
        note?.let { ChoiceNote(it, style = floatingText(12f)) }
    }
}

@Composable
private fun AddTile(
    icon: ImageVector,
    label: String,
    iconTint: Color,
    fill: Color,
    modifier: Modifier = Modifier,
    off: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .height(84.dp)
            .clip(PhonePanelTokens.TileShape)
            .background(fill)
            .clickable(role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (off) 4.dp else 8.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(IcodeSizes.IconXl))
        Text(label, style = floatingText(13f, FontWeight.Medium, color = if (off) IcodeColors.TextSecondary else IcodeColors.TextPrimary), maxLines = 1)
        if (off) Text("Off", style = floatingText(11f, color = IcodeColors.TextSecondary), maxLines = 1)
    }
}
