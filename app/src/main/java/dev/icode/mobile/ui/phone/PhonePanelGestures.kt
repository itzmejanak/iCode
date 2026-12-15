package dev.icode.mobile.ui.phone

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import dev.icode.mobile.domain.AssistantAttachment
import dev.icode.mobile.domain.AssistantAttachmentKind
import dev.icode.mobile.ui.SharedFiles
import dev.icode.mobile.ui.screens.tools.DraftFile
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Unified tap + long-press gesture discipline for scrollable rows inside the floating panel:
 * - Respects Android's system `ViewConfiguration.longPressTimeoutMillis` (~400 ms).
 * - Immediately cancels any pending hold once pointer travel exceeds `touchSlop`, so
 *   `LazyColumn` vertical scrolling always wins cleanly without false holds.
 * - Delays subtle scale feedback by a 90 ms grace window so scroll flings never flash.
 * - Fires `HapticFeedbackType.LongPress` at threshold and consumes release so tap never
 *   double-fires after a hold.
 */
internal fun Modifier.floatingRowGesture(
    enabled: Boolean = true,
    onTap: (() -> Unit)? = null,
    onHold: (() -> Unit)? = null,
    tapLabel: String? = null,
    holdLabel: String? = null,
): Modifier = composed {
    if (!enabled || (onTap == null && onHold == null)) return@composed this

    val currentTap by rememberUpdatedState(onTap)
    val currentHold by rememberUpdatedState(onHold)
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var pressing by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressing) PRESS_SCALE else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "floating_row_press",
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .semantics {
            if (currentTap != null) {
                onClick(label = tapLabel) {
                    currentTap?.invoke()
                    true
                }
            }
            if (currentHold != null) {
                onLongClick(label = holdLabel) {
                    currentHold?.invoke()
                    true
                }
                if (holdLabel != null) {
                    customActions = listOf(CustomAccessibilityAction(holdLabel) { currentHold?.invoke(); true })
                }
            }
        }
        .pointerInput(enabled, onTap != null, onHold != null) {
            val slop = viewConfiguration.touchSlop
            val holdMillis = viewConfiguration.longPressTimeoutMillis

            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (down.isConsumed) return@awaitEachGesture
                val startPos = down.position
                var movedPastSlop = false
                var longPressed = false

                val graceJob = if (currentHold != null) {
                    scope.launch {
                        delay(PRESS_GRACE_MILLIS)
                        if (!movedPastSlop && !longPressed) pressing = true
                    }
                } else {
                    null
                }

                try {
                    if (currentHold != null) {
                        val completedBeforeHold = withTimeoutOrNull(holdMillis) {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                                if (change.isConsumed || (change.position - startPos).getDistance() > slop) {
                                    movedPastSlop = true
                                    return@withTimeoutOrNull true
                                }
                                if (!change.pressed) {
                                    if (!change.isConsumed && !movedPastSlop) {
                                        currentTap?.invoke()
                                    }
                                    return@withTimeoutOrNull true
                                }
                            }
                        }
                        if (completedBeforeHold == null && !movedPastSlop) {
                            longPressed = true
                            pressing = false
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            currentHold?.invoke()
                            // Consume remaining movement/release so tap never double-fires.
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                if (!change.pressed) break
                            }
                        }
                    } else if (currentTap != null) {
                        val up = waitForUpOrCancellation()
                        if (up != null && !up.isConsumed && (up.position - startPos).getDistance() <= slop) {
                            currentTap?.invoke()
                        }
                    }
                } finally {
                    graceJob?.cancel()
                    pressing = false
                }
            }
        }
}

/**
 * Re-hydrates a sent message's [AssistantAttachment]s back into sendable [DraftFile]s.
 *
 * Workspace files point back to their workspace path; phone images/PDFs/text files are copied
 * into iCode's cache and exposed via `FileProvider` `content://` URIs BEFORE any `takeBack`
 * removes an emptied session folder, so re-sending works reliably across edits.
 */
internal fun rehydrateAttachments(
    context: Context,
    workspace: String?,
    attachments: List<AssistantAttachment>,
): List<DraftFile> {
    if (attachments.isEmpty()) return emptyList()
    val cacheFolder = File(context.cacheDir, EDIT_CACHE_FOLDER).apply { mkdirs() }
    val dayAgo = System.currentTimeMillis() - DAY_MILLIS
    cacheFolder.listFiles()?.filter { it.lastModified() < dayAgo }?.forEach(File::delete)

    return attachments.mapNotNull { att ->
        if (att.inWorkspace && workspace != null) {
            val file = File(workspace, att.name)
            if (file.isFile) return@mapNotNull DraftFile(file.path, att.name, att.kind)
        }
        val safeName = att.name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "attachment" }
        val target = File(cacheFolder, "edit-${System.nanoTime()}-$safeName")
        val copied = when {
            att.file != null -> runCatching {
                val src = File(att.file)
                if (src.isFile) { src.copyTo(target, overwrite = true); true } else false
            }.getOrDefault(false)
            att.kind == AssistantAttachmentKind.Text && att.text.isNotEmpty() -> runCatching {
                target.writeText(att.text)
                true
            }.getOrDefault(false)
            else -> false
        }
        if (!copied) return@mapNotNull null
        val uri = SharedFiles.uriOf(context, target) ?: return@mapNotNull null
        DraftFile(uri.toString(), att.name, att.kind)
    }
}

private const val PRESS_SCALE = 0.985f
private const val PRESS_GRACE_MILLIS = 90L
private const val EDIT_CACHE_FOLDER = "assistant-camera"
private const val DAY_MILLIS = 24L * 60 * 60 * 1000L
