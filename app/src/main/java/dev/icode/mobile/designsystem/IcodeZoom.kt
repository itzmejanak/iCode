package dev.icode.mobile.designsystem

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.isSpecified

/** How much a pinch has scaled the content inside [PinchToScaleText]; 1 everywhere else. */
val LocalCodeTextScale = compositionLocalOf { 1f }

private const val MIN_CODE_SCALE = 0.6f
private const val MAX_CODE_SCALE = 2.5f

/**
 * Two fingers silently pinch the text drawn inside [content] larger or smaller —
 * [MonoLine] and scaled views read [LocalCodeTextScale]. Only multi-touch is taken,
 * before the scrollable list sees it, so one finger still scrolls and taps still reach
 * buttons. Starts at [scale] and calls [onScaleCommit] once fingers lift so callers
 * can persist the user's chosen reading size cleanly (#74).
 */
@Composable
fun PinchToScaleText(
    modifier: Modifier = Modifier,
    scale: Float = 1f,
    minScale: Float = MIN_CODE_SCALE,
    maxScale: Float = MAX_CODE_SCALE,
    onScaleCommit: ((Float) -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val clampedInitial = scale.takeIf { it.isFinite() }?.coerceIn(minScale, maxScale) ?: 1f
    var liveScale by remember { mutableFloatStateOf(clampedInitial) }
    var pinching by remember { mutableStateOf(false) }
    val commit by rememberUpdatedState(onScaleCommit)

    LaunchedEffect(clampedInitial, minScale, maxScale) {
        if (!pinching) liveScale = clampedInitial
    }

    Box(
        modifier.pointerInput(minScale, maxScale) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var zoomed = false
                try {
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.count { it.pressed } >= 2) {
                            pinching = true
                            val zoom = event.calculateZoom()
                            if (zoom != 1f && zoom.isFinite()) {
                                liveScale = (liveScale * zoom).coerceIn(minScale, maxScale)
                                zoomed = true
                            }
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                } finally {
                    pinching = false
                    if (zoomed) commit?.invoke(liveScale)
                }
            }
        },
    ) {
        CompositionLocalProvider(LocalCodeTextScale provides liveScale, content = content)
    }
}

/** [this] with its size and line height multiplied by [factor]. */
fun TextStyle.scaledBy(factor: Float): TextStyle = if (factor == 1f) this else copy(
    fontSize = fontSize * factor,
    lineHeight = if (lineHeight.isSpecified) lineHeight * factor else lineHeight,
)
