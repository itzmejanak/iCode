package dev.icode.mobile.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow

/**
 * One select primitive — same tokens, same menu, two variants.
 *
 * Variant Card: labeled `IcodeCard` (settings). Variant Chip: compact row with caret (composer/toolbars).
 * Both use one menu with identical selected state (Accent + Check).
 */
enum class IcodeSelectVariant { Card, Chip }

@Composable
fun <T> IcodeSelect(
    options: List<T>,
    selected: T,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    variant: IcodeSelectVariant = IcodeSelectVariant.Card,
    optionDescription: ((T) -> String?)? = null,
    chipIcon: ImageVector? = null,
    chipRole: String? = null,
    /** What is true of the whole menu, said once under its options. */
    note: String? = null,
    /** Card: what stands where the caret does — an action on what is selected. */
    trailing: (@Composable RowScope.() -> Unit)? = null,
    /** Card: a line under the selected option that comes and goes, as an action's result does. */
    supporting: (@Composable () -> Unit)? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val dismiss = { expanded = false }
    when (variant) {
        IcodeSelectVariant.Card -> {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(IcodeSpacing.ItemGap)) {
                label?.let { SectionLabel(it) }
                Box {
                    IcodeCard(
                        modifier = Modifier.fillMaxWidth(),
                        borderColor = if (expanded) IcodeColors.Accent else IcodeColors.Outline,
                        onClick = { expanded = true },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(optionLabel(selected), style = IcodeType.Body.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
                                optionDescription?.invoke(selected)?.let { Text(it, style = IcodeType.Caption, maxLines = 1) }
                                supporting?.invoke()
                            }
                            trailing?.invoke(this)
                                ?: Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = "Choose", tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconMd))
                        }
                    }
                    SelectMenu(expanded, dismiss, options, selected, optionLabel, onSelect, optionDescription, note)
                }
            }
        }
        IcodeSelectVariant.Chip -> {
            Box(modifier = modifier) {
                Row(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(IcodeShapes.Small)
                        .clickable(onClickLabel = chipRole?.let { "Choose $it" } ?: "Choose ${label ?: optionLabel(selected)}") { expanded = true }
                        .semantics { if (chipRole != null) contentDescription = "$chipRole: ${optionLabel(selected)}" }
                        .padding(horizontal = IcodeSpacing.Space1, vertical = IcodeSpacing.Micro),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro),
                ) {
                    if (chipIcon != null) Icon(chipIcon, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconSm))
                    // Chip shows the selected value (not the generic label) — composer must read "claude-fable-5.1", not "Model".
                    Text(optionLabel(selected), style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, tint = IcodeColors.TextMuted, modifier = Modifier.size(IcodeSizes.IconSm))
                }
                SelectMenu(expanded, dismiss, options, selected, optionLabel, onSelect, optionDescription, note)
            }
        }
    }
}

@Composable
private fun <T> SelectMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    options: List<T>,
    selected: T,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
    optionDescription: ((T) -> String?)?,
    note: String?,
) {
    IcodeDropdownMenu(expanded, onDismiss) {
        options.forEach { option ->
            IcodeChoiceRow(
                optionLabel(option), optionDescription?.invoke(option), option == selected,
                onClick = { onDismiss(); onSelect(option) },
                modifier = Modifier.padding(horizontal = IcodeSpacing.Space1),
            )
        }
        note?.let { ChoiceNote(it, Modifier.padding(horizontal = IcodeSpacing.Space1)) }
    }
}

/** One choice of a menu or a panel's list: its name over what it means, in one short line; the [chosen] one tinted, with a check. */
@Composable
fun IcodeChoiceRow(
    label: String,
    description: String?,
    chosen: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = IcodeShapes.Small,
    labelStyle: TextStyle = IcodeType.Body,
    descriptionStyle: TextStyle = IcodeType.Caption,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = IcodeSizes.TouchTarget)
            .clip(shape)
            .background(if (chosen) IcodeColors.TextPrimary.copy(alpha = CHOSEN_TINT) else Color.Transparent)
            .selectable(selected = chosen, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = IcodeSpacing.Space2, vertical = IcodeSpacing.Space2 / 2),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro)) {
            Text(label, style = labelStyle.copy(color = if (chosen) IcodeColors.Accent else IcodeColors.TextPrimary))
            // An agent's own modes come with words of their own length.
            description?.let { Text(it, style = descriptionStyle, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        if (chosen) Icon(Icons.Outlined.Check, contentDescription = null, tint = IcodeColors.Accent, modifier = Modifier.size(IcodeSizes.IconMd))
    }
}

/** What is true of every choice above it. */
@Composable
fun ChoiceNote(text: String, modifier: Modifier = Modifier, style: TextStyle = IcodeType.Caption) {
    Column(modifier.padding(horizontal = IcodeSpacing.Space2, vertical = IcodeSpacing.Space1), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2 / 2)) {
        Divider()
        Text(text, style = style.copy(color = IcodeColors.TextMuted))
    }
}

private const val CHOSEN_TINT = 0.08f
