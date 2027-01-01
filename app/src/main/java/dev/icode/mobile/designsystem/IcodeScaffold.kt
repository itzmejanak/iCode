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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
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
 * On [IcodeLines]: its button's middle 24 from the side, its title from 58. Its [EdgeLine] closes the header. Pass an [AnnotatedString] title to style parts of it (e.g.
 * the product wordmark) independently from the rest of the text. [onTitleClick]
 * makes the title a choice, marked ▾ (the file explorer's places), and
 * [titleMenu] is drawn anchored under it. [leaving] says what [onBack]'s
 * button does: ← back, or ✕ out of a mode. [subtitleContent] stands where
 * [subtitle] would: a breadcrumb.
 */
@Composable
fun IcodeTopBar(
    title: AnnotatedString,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    onTitleClick: (() -> Unit)? = null,
    titleMenu: @Composable () -> Unit = {},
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
                IcodeBarKey(leaving.icon, leaving.label, onBack, wide = IcodeLines.Lead, tint = IcodeColors.TextPrimary)
            }
            // Without Back, the title starts where the content under it does.
            Box(Modifier.weight(1f).padding(start = if (onBack == null) IcodeKit.Edge else IcodeLines.LeadGap)) {
                Column(
                    modifier = if (onTitleClick == null) Modifier else Modifier.clip(IcodeShapes.Small).clickable(role = Role.Button, onClick = onTitleClick),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, style = IcodeType.PageTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (onTitleClick != null) {
                            Icon(Icons.Outlined.ArrowDropDown, contentDescription = "Choose", tint = IcodeColors.TextSecondary)
                        }
                    }
                    when {
                        subtitleContent != null -> subtitleContent()
                        subtitle != null -> Text(subtitle, style = IcodeType.PageWords, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                titleMenu()
            }
            // An icon button is wider than its icon: moved out, the last icon stands on the last line.
            Row(Modifier.offset(x = (IcodeSizes.TouchTarget - IcodeLines.End) / 2), verticalAlignment = Alignment.CenterVertically, content = actions)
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
    onTitleClick: (() -> Unit)? = null,
    titleMenu: @Composable () -> Unit = {},
    leaving: BarLeave = BarLeave.Back,
    subtitleContent: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    IcodeTopBar(AnnotatedString(title), modifier, subtitle, onBack, onTitleClick, titleMenu, leaving, subtitleContent, actions)
}

/** A word at a page's head instead of an icon: how what it shows stands. */
@Composable
fun IcodeHeadWord(text: String, color: Color) =
    Text(text, Modifier.padding(end = IcodeKit.Edge + (IcodeSizes.TouchTarget - IcodeLines.End) / 2), style = IcodeType.Bar.copy(color = color), maxLines = 1)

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
