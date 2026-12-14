package dev.icode.mobile.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeSheetOverlay
import dev.icode.mobile.designsystem.rememberPillsHidden
import dev.icode.mobile.designsystem.shownFor
import dev.icode.mobile.domain.NoticeIntent
import dev.icode.mobile.domain.notices.Notice
import dev.icode.mobile.domain.notices.NoticeAction
import dev.icode.mobile.domain.notices.NoticeRules
import dev.icode.mobile.domain.notices.NoticeTone
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * Notice presentation state over every screen (docs/engineering-rules.md): what last rang,
 * whether it is awake for its tone's duration, and which notice is open in [NoticeSheet].
 */
@Stable
internal class NoticeHostState {
    var told: Notice? by mutableStateOf(null)
        private set
    var awake by mutableStateOf(false)
        private set

    /** Increments each time a notice wakes the hub so its duration restarts cleanly. */
    var wakes by mutableIntStateOf(0)
        private set
    var shown: String? by mutableStateOf(null)
        private set

    /** Rings and wakes unless the notice is silent Done or the Notifications page is already open. */
    fun arrived(notice: Notice, pageOpen: Boolean) {
        if (!NoticeRules.rings(notice, pageOpen)) return
        told = notice
        wake()
    }

    fun wake() {
        awake = true
        wakes++
    }

    fun rest() {
        awake = false
    }

    /** Opens [id] in [NoticeSheet] and rests the wake state. */
    fun open(id: String) {
        rest()
        shown = id
    }

    fun close() {
        shown = null
    }
}

internal val LocalNotices = staticCompositionLocalOf<NoticeHostState> { error("NoticeHostState was not provided") }

/**
 * Provides [state] to [content] and hosts [NoticeSheet] when a notice is opened.
 */
@Composable
internal fun NoticeHost(
    state: NoticeHostState,
    notices: List<Notice>,
    pageOpen: Boolean,
    onAll: () -> Unit,
    onAct: (NoticeAction) -> Unit,
    content: @Composable () -> Unit,
) {
    val gateway = LocalICodeGateway.current
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalNotices provides state) { content() }
        state.shown?.let { id ->
            val notice = notices.firstOrNull { it.id == id }
            LaunchedEffect(id, notice == null) { if (notice == null) state.close() else gateway.dispatch(NoticeIntent.Read(id)) }
            notice?.let {
                IcodeSheetOverlay(onClose = state::close) {
                    NoticeSheet(
                        it,
                        Modifier.align(Alignment.BottomCenter),
                        onAct = { action ->
                            state.close()
                            onAct(action)
                        },
                        onDelete = {
                            gateway.dispatch(NoticeIntent.Delete(id))
                            state.close()
                        },
                        onAll = if (pageOpen) null else ({ state.close(); onAll() }),
                        onClose = state::close,
                    )
                }
            }
        }
    }
}

/** Live notice alert state driven into the unified floating hub. */
@Immutable
internal data class NoticeRingState(
    val unreadCount: Int,
    val tone: NoticeTone?,
    val awake: Boolean,
    val ringDegrees: Float,
    val toldTitle: String?,
    val onOpen: () -> Unit,
)

/**
 * Runs the bell's wake duration and swing animation while the hub is visible (`shownFor`),
 * returning [NoticeRingState] for the unified floating hub.
 */
@Composable
internal fun rememberNoticeRing(
    state: NoticeHostState,
    notices: List<Notice>,
    onAll: () -> Unit,
): NoticeRingState {
    val unread = notices.filter(NoticeRules::counted)
    val told = state.told
    val unreadTone = NoticeRules.bellTone(notices)
    val hidden = rememberPillsHidden()

    LaunchedEffect(state.wakes) {
        if (!state.awake) return@LaunchedEffect
        val millis = NoticeRules.bellMillis(NoticeRules.bellTone(notices) ?: state.told?.tone ?: NoticeTone.Info)
        if (state.told?.let(NoticeRules::kept) == false) delay(millis) else hidden.shownFor(millis)
        state.rest()
    }

    val ring = remember { Animatable(0f) }
    LaunchedEffect(told) {
        if (told == null) return@LaunchedEffect
        if (NoticeRules.kept(told)) hidden.first { !it }
        ring.snapTo(0f)
        ring.animateTo(1f, tween(RING_MILLIS, easing = LinearEasing))
        ring.snapTo(0f)
    }

    val p = ring.value
    val degrees = MAX_SWING_DEGREES * (1f - p) * sin(p * SWINGS * 2 * PI.toFloat())
    val activeTone = unreadTone ?: told?.tone?.takeIf { state.awake }

    return NoticeRingState(
        unreadCount = unread.size,
        tone = activeTone,
        awake = state.awake,
        ringDegrees = degrees,
        toldTitle = told?.title,
        onOpen = {
            val rang = told?.takeIf { state.awake && NoticeRules.kept(it) && notices.any { kept -> kept.id == it.id } }
            val one = rang ?: unread.singleOrNull()
            if (one != null) {
                state.open(one.id)
            } else {
                state.rest()
                onAll()
            }
        },
    )
}

private const val RING_MILLIS = 900
private const val MAX_SWING_DEGREES = 18f
private const val SWINGS = 3
