package dev.icode.mobile.ui.screens.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Save
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import dev.icode.mobile.designsystem.BarKeyAlign
import dev.icode.mobile.designsystem.IcodeBarKey
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeLines
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.domain.EditorKey
import dev.icode.mobile.ui.EditorKeyChip
import dev.icode.mobile.ui.LeftToRight

/**
 * The editor's keys row above the keyboard while typing: horizontally scrolling symbol/movement
 * keys plus a pinned Save icon on the right (design/v2/workspace/Editor Redesign.html).
 */
@Composable
internal fun EditorKeyRow(
    keys: List<EditorKey>,
    onKey: (EditorKey) -> Unit,
    dirty: Boolean = false,
    readOnly: Boolean = false,
    onSave: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) = LeftToRight {
    val canSave = dirty && !readOnly && onSave != null
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .heightIn(min = IcodeLines.Bar)
            .background(IcodeColors.Surface),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = IcodeSpacing.Space2, vertical = IcodeSpacing.Space1),
            horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
        ) {
            keys.forEach { key ->
                EditorKeyChip(
                    key,
                    Modifier.heightIn(min = IcodeSizes.TouchTarget).widthIn(min = IcodeSizes.TouchTarget),
                    compact = true,
                    onClick = { onKey(key) },
                )
            }
        }
        if (onSave != null) {
            IcodeBarKey(
                icon = Icons.Outlined.Save,
                description = "Save",
                onClick = onSave,
                modifier = Modifier.background(if (canSave) IcodeColors.AccentFill else Color.Transparent),
                wide = IcodeLines.End,
                enabled = canSave,
                tint = if (canSave) IcodeColors.OnAccent else IcodeColors.TextMuted,
                align = BarKeyAlign.Center,
            )
        }
    }
}
