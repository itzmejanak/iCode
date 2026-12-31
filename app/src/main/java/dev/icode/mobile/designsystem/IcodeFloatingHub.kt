package dev.icode.mobile.designsystem

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.icode.mobile.domain.ScreenEdge
import kotlinx.coroutines.delay

/**
 * The unified floating hub (Option D compact edge notch -> flush 212dp 3x2 + utility dock panel).
 * Closed at rest, it is a slim edge notch leaving ~98% of the canvas free; when [awake] (a notice
 * rings or a tool is suggested) it opens to a compact icon tab. Tapped, it expands flush from its
 * docked edge with [toolsContent] above [dockContent]. Drag directly on the closed notch to dock
 * on any screen edge.
 */
@Composable
fun IcodeFloatingHub(
    open: Boolean,
    onOpen: (Boolean) -> Unit,
    description: String,
    awake: Boolean,
    wakeTone: Color?,
    wakeBadge: Int?,
    wakeIsNotice: Boolean,
    ringDegrees: Float,
    pips: List<Color>,
    actions: List<CustomAccessibilityAction>,
    closeAfterMillis: Long,
    toolsContent: @Composable () -> Unit,
    dockContent: @Composable RowScope.() -> Unit,
) {
    val opened by rememberUpdatedState(onOpen)
    val edge = LocalPillEdge.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val moves = LocalPillMoves.current("the hub")
    var touches by remember { mutableIntStateOf(0) }
    val hidden = rememberPillsHidden()

    if (open) {
        LaunchedEffect(touches) {
            hidden.shownFor(closeAfterMillis)
            opened(false)
        }
    }

    val origin = transformOriginFor(edge, rtl)
    val align = panelAlignmentFor(edge)
    val showAction = CustomAccessibilityAction("Show hub") { opened(true); true }
    val hideAction = CustomAccessibilityAction("Hide hub") { opened(false); true }

    AnimatedContent(
        targetState = open,
        modifier = Modifier.wakeOnTouch { touches++ },
        transitionSpec = {
            if (targetState) {
                (fadeIn(tween(OPEN_MILLIS)) + scaleIn(tween(OPEN_MILLIS, easing = FastOutSlowInEasing), initialScale = OPEN_FROM, transformOrigin = origin)) togetherWith
                    fadeOut(tween(CLOSE_MILLIS / 2)) using SizeTransform(clip = false) { _, _ -> snap() }
            } else {
                fadeIn(tween(CLOSE_MILLIS)) togetherWith
                    (fadeOut(tween(CLOSE_MILLIS)) + scaleOut(tween(CLOSE_MILLIS, easing = FastOutSlowInEasing), targetScale = OPEN_FROM, transformOrigin = origin)) using
                    SizeTransform(clip = false) { _, _ -> snap(delayMillis = CLOSE_MILLIS) }
            }
        },
        contentAlignment = align,
        label = "floating-hub",
    ) { isOpen ->
        if (!isOpen) {
            ClosedHubNotch(
                edge = edge,
                description = description,
                awake = awake,
                wakeTone = wakeTone,
                wakeBadge = wakeBadge,
                wakeIsNotice = wakeIsNotice,
                ringDegrees = ringDegrees,
                pips = pips,
                touches = touches,
                onOpen = { opened(true) },
                actions = listOf(showAction) + actions + moves,
            )
        } else {
            val shape = edgeRoundedShape(edge, PANEL_CORNER)
            val line = edgeLine
            Column(
                Modifier
                    .width(IcodeSizes.HubPanelWidth)
                    .shadow(PANEL_ELEVATION, shape)
                    .clip(shape)
                    .background(IcodeColors.SurfaceElevated)
                    .then(if (line != null) Modifier.border(1.dp, line, shape) else Modifier)
                    .semantics { customActions = listOf(hideAction) + actions + moves },
            ) {
                Box(Modifier.padding(PANEL_PAD)) { toolsContent() }
                EdgeLine()
                Row(
                    Modifier.fillMaxWidth().height(IcodeSizes.HubDockHeight),
                    verticalAlignment = Alignment.CenterVertically,
                    content = dockContent,
                )
            }
        }
    }
}

@Composable
private fun ClosedHubNotch(
    edge: ScreenEdge,
    description: String,
    awake: Boolean,
    wakeTone: Color?,
    wakeBadge: Int?,
    wakeIsNotice: Boolean,
    ringDegrees: Float,
    pips: List<Color>,
    touches: Int,
    onOpen: () -> Unit,
    actions: List<CustomAccessibilityAction>,
) {
    var resting by remember { mutableStateOf(false) }
    LaunchedEffect(awake, touches) {
        resting = false
        if (awake) return@LaunchedEffect
        delay(IcodeResting.AFTER_MILLIS)
        resting = true
    }
    val rest by animateFloatAsState(
        if (resting) 1f else 0f,
        tween(if (resting) IcodeResting.SETTLE_MILLIS else IcodeResting.WAKE_MILLIS, easing = FastOutSlowInEasing),
        label = "hub-rest",
    )
    val pressed = remember { MutableInteractionSource() }
    val line = edgeLine
    val clickModifier = Modifier
        .graphicsLayer { alpha = 1f - (1f - IcodeResting.ALPHA) * rest }
        .keptFromBackGesture()
        .clickable(
            interactionSource = pressed,
            indication = null,
            role = Role.Button,
            onClickLabel = description,
            onClick = onOpen,
        )
        .semantics {
            contentDescription = description
            liveRegion = LiveRegionMode.Polite
            customActions = actions
        }

    if (awake) {
        val shape = edgeRoundedShape(edge, WAKE_CORNER)
        val w = if (edge.across) IcodeSizes.HubNotchLength else IcodeSizes.HubWakeWidth
        val h = if (edge.across) IcodeSizes.HubWakeWidth else IcodeSizes.HubWakeHeight
        val tint = wakeTone ?: IcodeColors.Accent
        Box(
            clickModifier
                .size(w, h)
                .shadow(WAKE_ELEVATION, shape)
                .clip(shape)
                .background(IcodeColors.SurfaceElevated)
                .then(if (line != null) Modifier.border(1.dp, line, shape) else Modifier)
                .indication(pressed, LocalIndication.current),
            contentAlignment = Alignment.Center,
        ) {
            if (wakeIsNotice) {
                Icon(
                    Icons.Outlined.Notifications,
                    contentDescription = description,
                    tint = tint,
                    modifier = Modifier
                        .size(IcodeSizes.IconXl)
                        .graphicsLayer {
                            rotationZ = ringDegrees
                            transformOrigin = TransformOrigin(0.5f, 0f)
                        },
                )
                IconMarks(wakeBadge ?: 0, dot = null)
            } else {
                Icon(Icons.Outlined.Apps, contentDescription = description, tint = tint, modifier = Modifier.size(IcodeSizes.IconXl))
            }
        }
    } else {
        val shape = edgeRoundedShape(edge, NOTCH_CORNER)
        val hitW = if (edge.across) IcodeSizes.HubNotchLength else IcodeSizes.HubNotchHit
        val hitH = if (edge.across) IcodeSizes.HubNotchHit else IcodeSizes.HubNotchLength
        val visW = if (edge.across) IcodeSizes.HubNotchLength else IcodeSizes.HubNotchThickness
        val visH = if (edge.across) IcodeSizes.HubNotchThickness else IcodeSizes.HubNotchLength
        val align = contentAlignmentFor(edge)
        Box(clickModifier.size(hitW, hitH), contentAlignment = align) {
            Box(
                Modifier
                    .size(visW, visH)
                    .clip(shape)
                    .background(IcodeColors.SurfaceElevated.copy(alpha = NOTCH_ALPHA))
                    .then(if (line != null) Modifier.border(1.dp, line.copy(alpha = NOTCH_ALPHA), shape) else Modifier)
                    .indication(pressed, LocalIndication.current),
                contentAlignment = Alignment.Center,
            ) {
                val barColor = wakeTone ?: IcodeColors.TextMuted
                if (edge.across) {
                    Row(horizontalArrangement = Arrangement.spacedBy(PIP_GAP), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(GRIP_LEN).height(GRIP_THICK).background(barColor, IcodeShapes.Pill))
                        pips.forEach { StatusDot(it, size = PIP_SIZE) }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(PIP_GAP), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.width(GRIP_THICK).height(GRIP_LEN).background(barColor, IcodeShapes.Pill))
                        pips.forEach { StatusDot(it, size = PIP_SIZE) }
                    }
                }
            }
        }
    }
}

/**
 * One tactile tile in the compact 3x2 workspace tool pad inside [IcodeFloatingHub].
 * When [workingTint] is set (e.g. a running Terminal command), the entire tile card gets a crisp
 * border in [workingTint] with no extra background fill overlay.
 */
@Composable
fun IcodeHubTile(
    icon: ImageVector,
    description: String,
    tint: Color,
    active: Boolean,
    suggestedTint: Color?,
    previous: Boolean,
    badge: Int?,
    workingTint: Color?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fill = when {
        active -> IcodeColors.AccentFill.copy(alpha = ACTIVE_FILL)
        suggestedTint != null -> suggestedTint.copy(alpha = SUGGEST_FILL)
        else -> IcodeColors.TextPrimary.copy(alpha = IDLE_FILL)
    }
    val borderWidth = if (workingTint != null) WORKING_BORDER_STROKE else 1.dp
    val stroke = when {
        workingTint != null -> workingTint
        active -> IcodeColors.Accent.copy(alpha = ACTIVE_BORDER)
        suggestedTint != null -> suggestedTint.copy(alpha = SUGGEST_BORDER)
        else -> null
    }
    Box(
        modifier
            .height(IcodeSizes.HubTileHeight)
            .clip(TILE_SHAPE)
            .background(fill)
            .then(if (stroke != null) Modifier.border(borderWidth, stroke, TILE_SHAPE) else Modifier)
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (previous && !active) UnderLine(IcodeColors.TextMuted, lift = PREV_LIFT)
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(IcodeSizes.IconLg))
        IconMarks(badge ?: 0, dot = null)
    }
}

/** One bottom utility button in [IcodeFloatingHub]'s 2-column Notices | Trash dock. */
@Composable
fun RowScope.IcodeHubDockButton(
    icon: ImageVector,
    label: String,
    description: String,
    tint: Color,
    count: Int?,
    countBg: Color,
    countFg: Color,
    onClick: () -> Unit,
    iconModifier: Modifier = Modifier,
) {
    Row(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick)
            .padding(horizontal = IcodeSpacing.Space1),
        horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = iconModifier.size(IcodeSizes.IconSm))
        Text(
            label,
            style = IcodeType.Label.copy(color = tint, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        if (count != null && count > 0) {
            Text(
                if (count > 99) "99+" else count.toString(),
                modifier = Modifier
                    .background(countBg, IcodeShapes.Pill)
                    .padding(horizontal = COUNT_PAD_H, vertical = COUNT_PAD_V),
                style = IcodeType.Badge.copy(color = countFg),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** Vertical 1dp hairline between the two bottom dock buttons. */
@Composable
fun HubDockDivider() {
    val line = edgeLine ?: IcodeColors.Outline
    Box(Modifier.width(1.dp).fillMaxHeight().background(line))
}

private fun edgeRoundedShape(edge: ScreenEdge, corner: Dp): Shape = when (edge) {
    ScreenEdge.Start -> RoundedCornerShape(topEnd = corner, bottomEnd = corner)
    ScreenEdge.End -> RoundedCornerShape(topStart = corner, bottomStart = corner)
    ScreenEdge.Top -> RoundedCornerShape(bottomStart = corner, bottomEnd = corner)
    ScreenEdge.Bottom -> RoundedCornerShape(topStart = corner, topEnd = corner)
}

private fun panelAlignmentFor(edge: ScreenEdge): Alignment = when (edge) {
    ScreenEdge.Start -> Alignment.BottomStart
    ScreenEdge.End -> Alignment.BottomEnd
    ScreenEdge.Top -> Alignment.TopCenter
    ScreenEdge.Bottom -> Alignment.BottomCenter
}

private fun contentAlignmentFor(edge: ScreenEdge): Alignment = when (edge) {
    ScreenEdge.Start -> Alignment.CenterStart
    ScreenEdge.End -> Alignment.CenterEnd
    ScreenEdge.Top -> Alignment.TopCenter
    ScreenEdge.Bottom -> Alignment.BottomCenter
}

private fun transformOriginFor(edge: ScreenEdge, rtl: Boolean): TransformOrigin = when (edge) {
    ScreenEdge.End -> TransformOrigin(if (rtl) 0f else 1f, 1f)
    ScreenEdge.Start -> TransformOrigin(if (rtl) 1f else 0f, 1f)
    ScreenEdge.Top -> TransformOrigin(0.5f, 0f)
    ScreenEdge.Bottom -> TransformOrigin(0.5f, 1f)
}

private fun Modifier.wakeOnTouch(touched: () -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        touched()
    }
}

private const val OPEN_MILLIS = 130
private const val CLOSE_MILLIS = 90
private const val OPEN_FROM = 0.92f
private const val NOTCH_ALPHA = 0.78f
private const val ACTIVE_FILL = 0.16f
private const val ACTIVE_BORDER = 0.38f
private const val SUGGEST_FILL = 0.10f
private const val SUGGEST_BORDER = 0.45f
private const val IDLE_FILL = 0.045f
private val NOTCH_CORNER = 6.dp
private val WAKE_CORNER = 8.dp
private val PANEL_CORNER = 8.dp
private val PANEL_PAD = 8.dp
private val PANEL_ELEVATION = 8.dp
private val WAKE_ELEVATION = 4.dp
private val TILE_SHAPE = RoundedCornerShape(6.dp)
private val WORKING_BORDER_STROKE = 1.5.dp
private val GRIP_THICK = 3.dp
private val GRIP_LEN = 22.dp
private val PIP_SIZE = 4.dp
private val PIP_GAP = 4.dp
private val PREV_LIFT = 3.dp
private val COUNT_PAD_H = 5.dp
private val COUNT_PAD_V = 1.dp
