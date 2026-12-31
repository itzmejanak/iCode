package dev.icode.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import dev.icode.mobile.R
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeShapes
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.domain.CodingAgentKind

/**
 * Brand mark for one first-party coding agent: reuses bundled `assets/ai-icons/` SVGs where
 * available and the OpenCode vector mark (`res/drawable/mark_agent_opencode.xml`).
 */
@Composable
internal fun CodingAgentIcon(
    kind: CodingAgentKind,
    size: Dp = IcodeSizes.IconMd,
    modifier: Modifier = Modifier,
    tint: Color = IcodeColors.TextPrimary,
) {
    when (kind) {
        CodingAgentKind.OpenCode -> Icon(
            imageVector = ImageVector.vectorResource(R.drawable.mark_agent_opencode),
            contentDescription = null,
            tint = tint,
            modifier = modifier.size(size),
        )
        CodingAgentKind.LarpCode -> Icon(
            imageVector = ImageVector.vectorResource(R.drawable.mark_agent_larpcode),
            contentDescription = null,
            tint = tint,
            modifier = modifier.size(size),
        )
        CodingAgentKind.Codex -> AiIcon("openai", size, modifier, tint, fallback = Icons.Outlined.SmartToy)
        CodingAgentKind.Claude -> AiIcon("claude", size, modifier, tint, fallback = Icons.Outlined.SmartToy)
        CodingAgentKind.DeepSeekHarness -> AiIcon("deepseek", size, modifier, tint, fallback = Icons.Outlined.SmartToy)
        CodingAgentKind.Antigravity -> AiIcon("gemini", size, modifier, tint, fallback = Icons.Outlined.SmartToy)
    }
}

/**
 * Surface badge holding a [CodingAgentIcon], matching [AiIconBadge]. An agent carrying a cap word
 * ([dev.icode.mobile.domain.AgentCapabilities.capTag]) also wears a small filled accent ∞ cap on
 * the badge's top-right corner — one implementation, so the cap follows the badge to every surface
 * (agents list, Hub header, Switch Model, floating picker) at any badge size or shape.
 */
@Composable
internal fun CodingAgentBadge(
    kind: CodingAgentKind,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    size: Dp = IcodeSizes.BadgeSm,
    iconSize: Dp = IcodeSizes.IconMd,
    shape: Shape = IcodeShapes.Small,
    background: Color = IcodeColors.SurfaceElevated,
) {
    Box(modifier = modifier.size(size)) {
        Box(
            Modifier.fillMaxSize().background(background, shape),
            contentAlignment = Alignment.Center,
        ) {
            CodingAgentIcon(
                kind = kind,
                size = iconSize,
                tint = if (highlighted) IcodeColors.Accent else IcodeColors.TextPrimary,
            )
        }
        if (kind.capabilities.capTag != null) {
            val capSize = size * CAP_FRACTION
            Box(
                Modifier.align(Alignment.TopEnd)
                    .offset(x = capSize * CAP_OVERHANG, y = -capSize * CAP_OVERHANG)
                    .size(capSize)
                    .background(IcodeColors.AccentFill, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                // Vector glyph at a fixed fraction of the circle: a text "∞" renders far smaller
                // than its font size suggests and looked lost inside the cap.
                Icon(
                    Icons.Outlined.AllInclusive,
                    contentDescription = null,
                    tint = IcodeColors.OnAccent,
                    modifier = Modifier.size(capSize * CAP_GLYPH_FRACTION),
                )
            }
        }
    }
}

/**
 * An agent's subtitle line with its cap word (e.g. "Unlimited" in "OpenCode fork · Unlimited")
 * accented semibold — the same accent as the badge cap, so word and cap read as one signal.
 * Text not carrying the cap word (version/account lines, errors) renders plain.
 */
@Composable
internal fun CodingAgentSubtitleText(kind: CodingAgentKind, text: String, style: TextStyle) {
    val cap = kind.capabilities.capTag
    val at = if (cap == null) -1 else text.lastIndexOf(cap)
    if (cap == null || at < 0) {
        Text(text, style = style, maxLines = 1)
    } else {
        Text(
            buildAnnotatedString {
                append(text.substring(0, at))
                withStyle(SpanStyle(color = IcodeColors.Accent, fontWeight = FontWeight.SemiBold)) { append(cap) }
                append(text.substring(at + cap.length))
            },
            style = style,
            maxLines = 1,
        )
    }
}

/** Badge-cap diameter as a fraction of the badge, how far it overhangs the corner, and its glyph's share of the cap. */
private const val CAP_FRACTION = 0.5f
private const val CAP_OVERHANG = 0.25f
private const val CAP_GLYPH_FRACTION = 0.66f
