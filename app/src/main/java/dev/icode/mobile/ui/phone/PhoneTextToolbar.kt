package dev.icode.mobile.ui.phone

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.MutatorMutex
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.icode.mobile.designsystem.IcodeColors
import kotlin.math.roundToInt
import kotlinx.coroutines.channels.Channel

/**
 * Provides Android's long-press text action bar (Paste, Cut, Copy, Select all, Autofill, and
 * `ACTION_PROCESS_TEXT` items) inside the floating accessibility overlay window.
 *
 * Compose's default Android toolbar provider calls `View.startActionMode(TYPE_FLOATING)`,
 * which only works inside an Activity's `DecorView` and silently returns `null` inside standalone
 * `WindowManager` overlays. Rendering inside our own overlay root restores every standard Android
 * long-press action cleanly without spawning child windows that would trigger `ACTION_OUTSIDE`.
 */
@Composable
internal fun ProvideOverlayTextContextMenu(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val provider = remember { OverlayTextContextMenuProvider() }
    var anchor by remember { mutableStateOf<LayoutCoordinates?>(null) }

    CompositionLocalProvider(LocalTextContextMenuToolbarProvider provides provider) {
        Box(modifier.onGloballyPositioned { anchor = it }) {
            content()
            val session = provider.active
            val coords = anchor
            if (session != null && coords != null && coords.isAttached) {
                OverlayTextToolbar(session, coords)
            }
        }
    }
}

private class OverlayTextContextMenuProvider : TextContextMenuProvider {
    private val mutex = MutatorMutex()
    var active by mutableStateOf<Session?>(null)
        private set

    override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
        mutex.mutate {
            val session = Session(dataProvider)
            active = session
            try {
                session.awaitClose()
            } finally {
                if (active === session) active = null
            }
        }
    }

    class Session(val dataProvider: TextContextMenuDataProvider) : TextContextMenuSession {
        private val closed = Channel<Unit>(Channel.CONFLATED)

        override fun close() {
            closed.trySend(Unit)
        }

        suspend fun awaitClose() {
            closed.receive()
        }
    }
}

@Composable
private fun OverlayTextToolbar(
    session: OverlayTextContextMenuProvider.Session,
    anchor: LayoutCoordinates,
) {
    val data = session.dataProvider.data()
    val items = remember(data) { data.components.filterIsInstance<TextContextMenuItem>() }
    if (items.isEmpty()) return

    BackHandler { session.close() }

    val bounds = session.dataProvider.contentBounds(anchor)
    val container = anchor.size
    val density = LocalDensity.current
    val marginPx = with(density) { TOOLBAR_MARGIN.roundToPx() }
    val gapPx = with(density) { TOOLBAR_GAP.roundToPx() }
    var toolbarSize by remember { mutableStateOf(IntSize.Zero) }

    val x = remember(bounds, container, toolbarSize, marginPx) {
        val centered = ((bounds.left + bounds.right) / 2f - toolbarSize.width / 2f).roundToInt()
        val maxX = (container.width - toolbarSize.width - marginPx).coerceAtLeast(marginPx)
        centered.coerceIn(marginPx, maxX)
    }
    val y = remember(bounds, container, toolbarSize, marginPx, gapPx) {
        val above = bounds.top.roundToInt() - toolbarSize.height - gapPx
        val below = bounds.bottom.roundToInt() + gapPx
        val maxY = (container.height - toolbarSize.height - marginPx).coerceAtLeast(marginPx)
        when {
            above >= marginPx -> above
            below + toolbarSize.height <= container.height - marginPx -> below
            else -> above.coerceIn(marginPx, maxY)
        }
    }

    val shape = RoundedCornerShape(22.dp)
    val maxWidth = with(density) { (container.width - marginPx * 2).coerceAtLeast(0).toDp() }
    Row(
        modifier = Modifier
            .zIndex(10f)
            .offset { IntOffset(x, y) }
            .onSizeChanged { toolbarSize = it }
            .alpha(if (toolbarSize == IntSize.Zero) 0f else 1f)
            .widthIn(max = maxWidth)
            .shadow(12.dp, shape)
            .clip(shape)
            .background(IcodeColors.SurfaceElevated)
            .border(1.dp, IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_CHIP), shape)
            .horizontalScroll(rememberScrollState())
            .height(TOOLBAR_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { index, item ->
            if (index > 0) {
                Box(
                    Modifier
                        .width(1.dp)
                        .height(20.dp)
                        .background(IcodeColors.TextPrimary.copy(alpha = PhonePanelTokens.BORDER_HAIRLINE)),
                )
            }
            Box(
                modifier = Modifier
                    .height(TOOLBAR_HEIGHT)
                    .clickable(role = Role.Button) { runCatching { item.onClick(session) } }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(item.label, style = floatingText(14f, FontWeight.Medium), maxLines = 1)
            }
        }
    }
}

private val TOOLBAR_HEIGHT = 44.dp
private val TOOLBAR_MARGIN = 12.dp
private val TOOLBAR_GAP = 10.dp
