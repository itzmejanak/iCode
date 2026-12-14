package dev.icode.mobile.designsystem

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/**
 * A compact icon action used in the Home status bar: [icon] in [tint] (muted when not [enabled]),
 * [IcodeSizes.DockedAction] wide and [IcodeSizes.DockedPill] tall, with optional [badge], working
 * card border [ring], status [dot], and bottom [line].
 */
@Composable
fun IcodeDockedAction(
    icon: ImageVector,
    description: String?,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    badge: Int? = null,
    dot: Color? = null,
    ring: Color? = null,
    line: Color? = null,
) {
    val pressed = remember { MutableInteractionSource() }
    Box(
        modifier
            .width(IcodeSizes.DockedAction)
            .height(IcodeSizes.DockedPill)
            .clickable(pressed, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(ACTION_BOX)
                .clip(ACTION_SHAPE)
                .then(if (ring != null) Modifier.border(WORKING_STROKE, ring, ACTION_SHAPE) else Modifier)
                .indication(pressed, LocalIndication.current),
        )
        line?.let { UnderLine(it, lift = LINE_LIFT) }
        Icon(icon, contentDescription = description, tint = if (enabled) tint else IcodeColors.TextMuted, modifier = Modifier.size(IcodeSizes.IconXl))
        IconMarks(badge ?: 0, dot)
    }
}

private val LINE_LIFT = 5.dp
private val ACTION_BOX = 38.dp
private val ACTION_SHAPE = RoundedCornerShape(6.dp)
private val WORKING_STROKE = 1.5.dp
