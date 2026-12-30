package dev.icode.mobile.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.PinchToScaleText
import dev.icode.mobile.designsystem.scaledBy
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.ZoomSettings
import dev.icode.mobile.domain.ZoomSurface
import dev.icode.mobile.ui.LocalWorkspacePreferences
import dev.icode.mobile.ui.LocalWorkspacePreferencesRepository
import kotlinx.coroutines.launch

/**
 * Shared geometry, alpha tokens, and lightweight helpers for the 15-state floating assistant UI.
 * Every color derives strictly from [IcodeColors] semantic tokens so Dark, Light, AMOLED, and all
 * theme variants render accurately with zero invented colors.
 */
internal object PhonePanelTokens {
    const val PANEL_ALPHA = 0.94f
    const val PANEL_CONTENT_ALPHA = 0.96f
    const val PANEL_DENSE_ALPHA = 0.97f
    const val CARD_ALPHA = 0.96f
    const val CHIP_ALPHA = 0.88f
    const val STEP_PILL_ALPHA = 0.94f

    const val TINT_SUBTLE = 0.06f
    const val TINT_TILE = 0.07f
    const val TINT_PILL = 0.08f
    const val TINT_BUBBLE = 0.10f
    const val BORDER_HAIRLINE = 0.08f
    const val BORDER_SUBTLE = 0.12f
    const val BORDER_CHIP = 0.16f
    const val BORDER_BUTTON = 0.18f
    const val HANDLE_ALPHA = 0.25f
    const val BANNER_ALPHA = 0.10f
    const val STOP_ALPHA = 0.16f

    val PanelRadius = 28.dp
    val PanelShape = RoundedCornerShape(topStart = PanelRadius, topEnd = PanelRadius)
    val CardShape = RoundedCornerShape(26.dp)
    val TileShape = RoundedCornerShape(18.dp)
    val ComposerShape = RoundedCornerShape(28.dp)
    val UserBubbleShape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 4.dp)
    val BannerShape = RoundedCornerShape(14.dp)

    val IconButtonSize = 44.dp
    val ComposerHeight = 56.dp
    val ChipHeight = 44.dp
    val HandleWidth = 40.dp
    val HandleHeight = 4.dp
}

/** Silent two-finger pinch surface persisted to [ZoomSurface.FloatingChat] (#74). */
@Composable
internal fun FloatingPinchSurface(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val scale = LocalWorkspacePreferences.current.zoom.floatingChat
    val repo = LocalWorkspacePreferencesRepository.current
    val scope = rememberCoroutineScope()
    PinchToScaleText(
        modifier = modifier,
        scale = scale,
        minScale = ZoomSettings.FLOATING_MIN_SCALE,
        maxScale = ZoomSettings.FLOATING_MAX_SCALE,
        onScaleCommit = { committed -> scope.launch { repo.setContentZoom(ZoomSurface.FloatingChat, committed) } },
        content = content,
    )
}

/** Scales from [IcodeType.Body] (14 sp at 100%) so the floating UI honors the user's UI text scale. */
@Composable
internal fun floatingText(
    sizeSp: Float,
    weight: FontWeight = FontWeight.Normal,
    color: Color = IcodeColors.TextPrimary,
    lineHeightRatio: Float? = null,
): TextStyle {
    val base = IcodeType.Body.scaledBy(sizeSp / BODY_BASE_SP)
    return base.copy(
        fontWeight = weight,
        color = color,
        lineHeight = lineHeightRatio?.let { base.fontSize * it } ?: base.lineHeight,
    )
}

/** Soft foreground tint for icon buttons (`.ib` in the design spec), derived from semantic palette colors. */
@Composable
internal fun iconButtonTint(): Color = lerp(IcodeColors.TextSecondary, IcodeColors.TextPrimary, 0.6f)

/** Draws a crisp 1 dp hairline along the rounded top corners and top edge of the bottom sheet. */
internal fun Modifier.panelTopHairline(color: Color, radius: Dp = PhonePanelTokens.PanelRadius): Modifier = drawWithContent {
    drawContent()
    val stroke = 1.dp.toPx()
    val half = stroke / 2f
    val r = radius.toPx().coerceAtMost(size.width / 2f).coerceAtMost(size.height)
    val path = Path().apply {
        moveTo(half, r)
        arcTo(Rect(half, half, 2 * r - half, 2 * r - half), 180f, 90f, false)
        lineTo(size.width - r, half)
        arcTo(Rect(size.width - 2 * r + half, half, size.width - half, 2 * r - half), 270f, 90f, false)
    }
    drawPath(path, color = color, style = Stroke(width = stroke))
}

/** Compact 44 dp circular icon button used across the floating header, composer, and answer actions. */
@Composable
internal fun FloatingIconButton(
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = iconButtonTint(),
    containerColor: Color = Color.Transparent,
    iconSize: Dp = IcodeSizes.IconLg,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .size(PhonePanelTokens.IconButtonSize)
            .clip(CircleShape)
            .background(containerColor)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) tint else IcodeColors.TextMuted,
            modifier = Modifier.size(iconSize),
        )
    }
}

/** Outlined pill action button shared by approval, pause, and failure cards. */
@Composable
internal fun OutlinedPillButton(
    label: String,
    modifier: Modifier = Modifier,
    height: Dp = 44.dp,
    fontSizeSp: Float = 14f,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .heightIn(min = height)
            .clip(IcodeShapes.Pill)
            .border(1.dp, IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_BUTTON), IcodeShapes.Pill)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = floatingText(fontSizeSp, FontWeight.Medium),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Amber status dot + label used for "Needs your OK" and "Waiting for you". */
@Composable
internal fun AmberStatusBadge(label: String, spacing: Dp = 8.dp) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(IcodeColors.Amber))
        Text(text = label, style = floatingText(13f, color = IcodeColors.Amber))
    }
}

/** Filters internal routing/pending steps so the floating UI never duplicates active cards or leaks internals. */
internal fun visibleFloatingSteps(steps: List<AssistantEntry.Step>, state: AssistantState): List<AssistantEntry.Step> =
    steps.filter { step ->
        step.call.tool != PHONE_DONE_TOOL &&
            step.call.id != state.clarification?.call?.id &&
            step.call.id != state.approval?.call?.id
    }

/** Filters floating chat rows in chronological order (oldest first; reversed for bottom-anchored layout). */
internal fun floatingVisibleEntries(rows: List<AssistantEntry>, state: AssistantState): List<AssistantEntry> =
    rows.mapNotNull { row ->
        when (row) {
            is AssistantEntry.Said, is AssistantEntry.Answer -> row
            is AssistantEntry.Step -> visibleFloatingSteps(listOf(row), state).singleOrNull()
            is AssistantEntry.Steps -> visibleFloatingSteps(row.steps, state).takeIf { it.isNotEmpty() }?.let { row.copy(steps = it) }
            is AssistantEntry.Reasoning, is AssistantEntry.Compacted -> null
        }
    }

/** Strips raw accessibility element indices and `phone_` prefixes into natural, readable labels. */
internal fun humanizePhoneText(raw: String): String {
    var text = raw.trim()
    if (text.isEmpty()) return ""
    // Replace bare numbered targets that have no trailing quoted label before stripping indices.
    text = BARE_INTO_INDEX.replace(text, "into field")
    text = BARE_TAP_INDEX.replace(text) { "${it.groupValues[1]} element" }
    text = NODE_INDEX_REGEX.replace(text, " ")
    text = PHONE_TOOL_PREFIX_REGEX.replace(text, "")
    text = text.replace('_', ' ')
    text = MULTI_SPACE_REGEX.replace(text, " ").trim()
    return text.ifEmpty { raw.trim() }
}

/** Summarizes a batch of completed steps in natural language, covering phone and workspace tools alike. */
internal fun humanizeStepsSummary(steps: List<AssistantEntry.Step>): String {
    val clean = steps.filter { it.call.tool != PHONE_DONE_TOOL }
    if (clean.isEmpty()) return ""
    clean.singleOrNull()?.let { return humanizePhoneText(it.call.summary) }
    val counts = clean.groupingBy { it.call.known }.eachCount()
    return counts.entries.joinToString(", ") { (tool, count) ->
        phoneToolPhrase(tool, count)
            ?: AssistantToolName.of(tool)?.did(count)
            ?: humanizePhoneText(tool).lowercase().let { name -> if (count == 1) "used $name" else "used $name $count times" }
    }.replaceFirstChar(Char::uppercaseChar)
}

private fun phoneToolPhrase(tool: String, count: Int): String? = when (tool) {
    "phone_capabilities" -> if (count == 1) "checked phone capabilities" else "checked phone capabilities $count times"
    "phone_foreground" -> if (count == 1) "checked the foreground app" else "checked the foreground app $count times"
    "phone_packages" -> if (count == 1) "queried installed apps" else "queried installed apps $count times"
    "phone_launch" -> if (count == 1) "launched an app or intent" else "launched apps or intents $count times"
    "phone_clipboard" -> if (count == 1) "used the clipboard" else "used the clipboard $count times"
    "phone_settings" -> if (count == 1) "used device settings" else "used device settings $count times"
    "phone_notifications" -> if (count == 1) "checked notifications" else "checked notifications $count times"
    "phone_media" -> if (count == 1) "queried media or files" else "queried media or files $count times"
    "phone_package_ops" -> if (count == 1) "managed a package" else "managed packages $count times"
    "phone_screen" -> if (count == 1) "read the screen" else "read the screen $count times"
    "phone_look" -> if (count == 1) "looked at the screen" else "looked at the screen $count times"
    "phone_open_app" -> if (count == 1) "opened an app" else "opened $count apps"
    "phone_open" -> if (count == 1) "opened a link" else "opened $count links"
    "phone_tap" -> if (count == 1) "tapped once" else "tapped $count times"
    "phone_type" -> if (count == 1) "typed text" else "typed $count times"
    "phone_scroll" -> if (count == 1) "scrolled" else "scrolled $count times"
    "phone_key" -> if (count == 1) "pressed a key" else "pressed $count keys"
    "phone_hand_over" -> if (count == 1) "handed over a step" else "handed over $count steps"
    else -> null
}

private const val BODY_BASE_SP = 14f
private const val PHONE_DONE_TOOL = "phone_done"
private val BARE_INTO_INDEX = Regex("""\binto\s+\[\d+](?!\s*[“"])""")
private val BARE_TAP_INDEX = Regex("""\b(Tap|Hold)\s+\[\d+](?!\s*[“"])""")
private val NODE_INDEX_REGEX = Regex("""\s*\[\d+]\s*""")
private val PHONE_TOOL_PREFIX_REGEX = Regex("""\bphone_""", RegexOption.IGNORE_CASE)
private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")
