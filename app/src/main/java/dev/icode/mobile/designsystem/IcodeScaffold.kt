package dev.icode.mobile.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Application shell: background, content clamp and system-bar insets. */
@Composable
fun IcodeScreen(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(IcodeColors.Background),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = IcodeSizes.ContentMaxWidth)
                .statusBarsPadding()
                // The software keyboard must not cover content. Taking the
                // union rather than chaining imePadding() after
                // navigationBarsPadding() avoids adding both insets at once.
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
        ) {
            content()
        }
    }
}

/**
 * A page's content under its top bar, scrolling: [IcodeSpacing.Gutter] from the screen's edges, its
 * sections ([IcodeSection]) [IcodeSpacing.SectionGap] apart (docs/design-and-navigation.md).
 */
@Composable
fun IcodePageColumn(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(IcodeSpacing.Gutter),
        verticalArrangement = Arrangement.spacedBy(IcodeSpacing.SectionGap),
        content = content,
    )
}

/**
 * Workspace, page and sheet header with optional back and action slots.
 *
 * On [IcodeLines]: its leading key aligns its left optical edge with [IcodeKit.Edge] (18 dp) inside
 * [IcodeLines.Lead] (48 dp), its title starts at 58 dp, and its trailing key aligns its right
 * optical edge with [IcodeKit.Edge] via [BarKeyAlign.End] (or [IcodeHeadAction] / [IcodeHeadWord]).
 * Its [EdgeLine] closes the header. Pass an [AnnotatedString] title to style parts of it
 * independently. [leaving] says what [onBack]'s button does: ← back, or ✕ out of a mode.
 * [subtitleContent] stands where [subtitle] would: a breadcrumb.
 */
@Composable
fun IcodeTopBar(
    title: AnnotatedString,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    leaving: BarLeave = BarLeave.Back,
    subtitleContent: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IcodeLines.PageHead),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IcodeBarKey(leaving.icon, leaving.label, onBack, wide = IcodeLines.Lead, tint = IcodeColors.TextPrimary, align = BarKeyAlign.Start)
            }
            // Without Back, the title starts where the content under it does.
            Column(Modifier.weight(1f).padding(start = if (onBack == null) IcodeKit.Edge else IcodeLines.LeadGap)) {
                Text(title, style = IcodeType.PageTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                when {
                    subtitleContent != null -> subtitleContent()
                    subtitle != null -> Text(subtitle, style = IcodeType.PageWords, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        }
        EdgeLine()
    }
}

/** String-title convenience overload of [IcodeTopBar]. */
@Composable
fun IcodeTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    leaving: BarLeave = BarLeave.Back,
    subtitleContent: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    IcodeTopBar(AnnotatedString(title), modifier, subtitle, onBack, leaving, subtitleContent, actions)
}

/** A word at a page's head instead of an icon: how what it shows stands. */
@Composable
fun IcodeHeadWord(text: String, color: Color) =
    Text(text, Modifier.padding(end = IcodeKit.Edge), style = IcodeType.Bar.copy(color = color), maxLines = 1)

/** A word at a page's head that does something to all of the page: Clear. It ends where the cards under it do. */
@Composable
fun IcodeHeadAction(text: String, onClick: () -> Unit) = Box(
    Modifier.padding(end = IcodeKit.Edge - 12.dp).heightIn(min = IcodeSizes.TouchTarget).clip(IcodeKit.Button).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
    contentAlignment = Alignment.Center,
) { Text(text, style = IcodeType.SmallAction.copy(color = IcodeColors.TextPrimary), maxLines = 1) }

/** What a top bar's leading button does: ← back, or ✕ out of a mode — selection (docs/workspaces-and-files.md). */
enum class BarLeave(val icon: ImageVector, val label: String) {
    Back(Icons.AutoMirrored.Outlined.ArrowBack, "Back"),
    Selection(Icons.Outlined.Close, "Leave selection"),
}

/**
 * A setup page — onboarding's, and a rebuild of the runtime — drawn one way, so they read as one flow
 * (docs/design-and-navigation.md): its [stage] in small capitals at the top, the page, and its
 * [bar] at the foot ([IcodeActionBar], as every page's). The page sets its own [IcodeSpacing.Gutter],
 * as [IcodePageColumn] does.
 */
@Composable
fun IcodeSetupPage(
    stage: String,
    bar: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    /** When set (0-based), draws a thin segmented onboarding progress bar across the top instead of a text stage header. */
    stepIndex: Int? = null,
    stepCount: Int = 4,
    stepError: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxSize()) {
        if (stepIndex != null && stepCount > 0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = IcodeSpacing.Gutter, top = IcodeSpacing.Space4, end = IcodeSpacing.Gutter),
                horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
            ) {
                repeat(stepCount) { index ->
                    val color = when {
                        index < stepIndex -> IcodeColors.Accent.copy(alpha = DONE_SEGMENT_ALPHA)
                        index == stepIndex -> if (stepError) IcodeColors.Error else IcodeColors.Accent
                        else -> IcodeColors.SurfaceTrack
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(IcodeSizes.SetupSegmentHeight)
                            .clip(IcodeShapes.Track)
                            .background(color),
                    )
                }
            }
        } else {
            Text(
                stage.uppercase(),
                modifier = Modifier.padding(start = IcodeSpacing.Gutter, top = IcodeSpacing.Space6, end = IcodeSpacing.Gutter),
                style = IcodeType.MonoSmall,
            )
        }
        Column(Modifier.weight(1f).fillMaxWidth(), content = content)
        bar()
    }
}

private const val DONE_SEGMENT_ALPHA = 0.45f

/** Full-page heading used by setup and permission screens without a top bar. */
@Composable
fun PageHeading(
    title: String,
    modifier: Modifier = Modifier,
    description: String? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
    ) {
        Text(title, style = IcodeType.PageTitle)
        if (description != null) Text(description, style = IcodeType.Body, color = IcodeColors.TextSecondary)
    }
}
