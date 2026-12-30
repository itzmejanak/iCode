package dev.icode.mobile.ui.phone

import android.content.Context
import android.view.MotionEvent
import android.view.View
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.icode.mobile.data.phone.PhoneOverlayHost
import dev.icode.mobile.data.phone.PhoneStage
import dev.icode.mobile.data.runtime.TerminalSessionManager
import dev.icode.mobile.data.settings.AndroidWorkspacePreferencesRepository
import dev.icode.mobile.data.workspace.ICodeProcess
import dev.icode.mobile.designsystem.PaletteKind
import dev.icode.mobile.domain.ICodeEffect
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.LiveVoiceIntent
import dev.icode.mobile.domain.NoticeIntent
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.PhoneIntent
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.WorkspacePreferences
import dev.icode.mobile.domain.notices.PhoneNotices
import dev.icode.mobile.domain.phone.PearGround
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.domain.phone.PhoneOverlay
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.LocalWorkspacePreferences
import dev.icode.mobile.ui.LocalWorkspacePreferencesRepository
import dev.icode.mobile.ui.appearancePalette
import dev.icode.mobile.ui.systemDark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The bubble and the floating panel on [pear], and over other apps the glow and the cursor too (docs/voice-and-phone-control.md). */
internal class PhoneOverlays(private val pear: PearHost) : PhoneOverlayHost {
    private val context = pear.context
    private val gateway = ICodeProcess.attach(context)
    private val preferencesRepo = AndroidWorkspacePreferencesRepository(context)
    private val windows = OverlayWindows(pear.windows, pear.windowType) { putAway() }
    private val scope = MainScope()
    private val glow = PhoneGlow(context, windows)
    private val cursor = PhoneCursorOverlay(context, windows, scope)
    private val presence = PhonePresence()

    override val stage: PhoneStage get() = cursor

    private var snapshot by mutableStateOf<ICodeSnapshot?>(null)
    private var under = PearStage(PearGround.SetUp)
    private var preferences by mutableStateOf(WorkspacePreferences(workspaceLocation = null, loaded = false))
    private var overlay by mutableStateOf(PhoneOverlay(bubble = false, glow = PhoneOverlay.Glow.Off, look = PearState.Idle, working = false, asking = false, step = null))
    private var bubbleOut = false
    private var wordsOut = false
    private var lastHandsOffActing = false

    private val control = PanelControl(pear, gateway, presence, scope, now = { snapshot }, overlay = { overlay }, ground = { under.ground }, show = ::show)
    private val owner = OverlayOwner(onBack = control::back)
    private val bubble = ComposeView(context)
    private val bubbleWindow = OverlayFrame(context, touched = { drag.finger = it.rawX to it.rawY }, changed = { turned(); bubble.post(::turned) }).apply { addView(bubble) }
    private val panel = ComposeView(context)
    private val panelWindow = OverlayFrame(context, canHandleBack = { presence.open || (presence.handsOff && askingCardNeedsIme(snapshot)) }, back = owner.onBackPressedDispatcher::onBackPressed, touched = ::outside).apply { addView(panel) }
    private val words = ComposeView(context)
    private val place = BubblePlacement(windows, bubbleWindow, panelWindow, context.getSharedPreferences(PLACE_PREFERENCES, Context.MODE_PRIVATE))
    private val drag: BubbleDrag = BubbleDrag(windows, place, ComposeView(context), ::dropped)

    init {
        owner.start()
        listOf(bubbleWindow, panelWindow, words, drag.target).forEach {
            it.setViewTreeLifecycleOwner(owner)
            it.setViewTreeSavedStateRegistryOwner(owner)
            it.setViewTreeOnBackPressedDispatcherOwner(owner)
        }
        bubble.setContent {
            PearTheme(preferences) {
                snapshot?.let { snap ->
                    val surface = presence.surface(overlay.asking, overlay.working, overlay.liveVoice, hasAskingOverlayCard(snap))
                    PhoneBubble(
                        BubbleView(
                            overlay = overlay,
                            open = presence.open || surface == PanelSurface.LiveVoice,
                            flash = presence.moments.flash,
                            moment = presence.moments.last,
                            tucked = place.tucked,
                            resting = place.resting,
                            looksRight = place.spot.looksRight(),
                            dragging = place.dragging,
                            lean = place.lean,
                            landings = place.landings,
                            activeKey = cursor.activeKey,
                        ),
                        BubbleActions(control::tap, drag::move, drag::end),
                    )
                }
            }
        }
        words.setContent { PearTheme(preferences) { BubbleWords(overlay.step?.takeIf { it.isNotBlank() } ?: "Working…", place.spot.edge == BubbleEdge.Bottom, place::wordsLeft) } }
        panel.setContent { PearTheme(preferences) { snapshot?.let { PanelContent(it) } } }
        drag.target.setContent { PearTheme(preferences) { PhoneBubbleTarget(overlay.working, drag.overTarget) } }
        val visible = TerminalSessionManager.get(context).screenVisible
        val appearance = preferencesRepo.values(null)
        scope.launch {
            // iCode's own window is hidden and shown with iCode: there the page stays the ground.
            val page = combine(visible, iCodeStage) { front, shown -> if (front || pear.phone == null) shown else PearStage(PearGround.Abroad) }
            combine(gateway.snapshot, page, appearance, ::Triple).collect { (next, stands, prefs) ->
                if (snapshot == null) control.began(next)
                snapshot = next
                under = stands
                preferences = prefs
                control.update(next)
                show()
            }
        }
        if (pear.phone == null) scope.launch { visible.collect(owner::seen) }
        scope.launch { gateway.effects.collect { effect -> if (effect is ICodeEffect.ShareChat) control.share(effect) } }
        scope.launch { presence.passing(free = { overlay.look == PearState.Idle && !overlay.asking }, ::show) }
        scope.launch { snapshotFlow { place.dragging }.collect { words() } }
    }

    override fun detach() {
        putAway()
        place.greeted = false
        owner.stop()
        ICodeProcess.detach()
    }

    private fun putAway() {
        if (lastHandsOffActing) { lastHandsOffActing = false; pear.phone?.setTurnKeyboardSuppressed(false) }
        scope.cancel()
        cursor.hide()
        glow.hide()
        place.drop(away = true)
        listOf(bubbleWindow, panelWindow, words, drag.target).forEach(windows::remove)
        bubbleOut = false
        wordsOut = false
        presence.closed()
    }

    override suspend fun hideForCapture() = withContext(Dispatchers.Main) {
        cursor.setCaptureHidden(true)
        glow.capture(hidden = true)
        listOf(bubbleWindow, panelWindow, words).forEach { it.visibility = View.INVISIBLE }
        delay(FRAME_MILLIS)
    }

    override suspend fun showAfterCapture() = withContext(Dispatchers.Main) {
        glow.capture(hidden = false)
        listOf(bubbleWindow, panelWindow, words).forEach { it.visibility = View.VISIBLE }
        cursor.setCaptureHidden(false)
    }

    override suspend fun <T> withTouchPassthrough(hit: PhoneBounds?, block: suspend () -> T): T {
        val needsPassthrough = withContext(Dispatchers.Main.immediate) {
            if (!bubbleOut || !place.intersectsBubble(hit)) return@withContext false
            place.setTouchPassthrough(true)
            delay(TOUCH_FRAME_MILLIS)
            true
        }
        if (!needsPassthrough) return block()
        return try {
            block()
        } finally {
            withContext(Dispatchers.Main + NonCancellable) { place.setTouchPassthrough(false) }
        }
    }

    override suspend fun clearScreen() = withContext(Dispatchers.Main) { control.clearScreen() }

    override fun finish(what: PhoneFinish) = control.finish(what)

    @Composable
    private fun PanelContent(now: ICodeSnapshot) {
        val surface = presence.surface(overlay.asking, overlay.working, overlay.liveVoice, hasAskingOverlayCard(now))
        val view = PanelView(surface, overlay, now, presence)
        CompositionLocalProvider(
            LocalICodeSnapshot provides now,
            LocalICodeGateway provides gateway,
            LocalWorkspacePreferences provides preferences,
            LocalWorkspacePreferencesRepository provides preferencesRepo,
            LocalOnBackPressedDispatcherOwner provides owner,
        ) {
            if (surface == PanelSurface.Done || surface == PanelSurface.LiveVoice) {
                PhonePanelWindow(view, control.actions, onDismissDone = { presence.noted(); show() }, onToggleAskingEdge = { presence.askingAtTop = !presence.askingAtTop; show() })
            } else {
                val align = if (surface == PanelSurface.Asking && presence.askingAtTop) Alignment.TopCenter else Alignment.BottomCenter
                ProvideOverlayTextContextMenu(Modifier.fillMaxWidth()) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = align) {
                        PhonePanelWindow(view, control.actions, onDismissDone = { presence.noted(); show() }, onToggleAskingEdge = { presence.askingAtTop = !presence.askingAtTop; show() })
                    }
                }
            }
        }
    }

    private fun show() {
        val now = snapshot ?: return
        val next = PhoneOverlay.of(now.assistant, now.voice, now.phone, under.ground, presence.looking, now.mcp.question, now.codingAgents.pendingActions.isNotEmpty(), now.codingAgents.runningCommands.isNotEmpty())
        overlay = next
        val handsOffActing = now.assistant.turn?.onPhone == true && !next.asking && !presence.open && !presence.looking
        if (handsOffActing != lastHandsOffActing) { lastHandsOffActing = handsOffActing; pear.phone?.setTurnKeyboardSuppressed(handsOffActing) }
        if (pear.phone != null) act(next.glow)
        if (!windows.usable) return
        val hasCard = hasAskingOverlayCard(now); val askingNeedsIme = askingCardNeedsIme(now)
        val surface = presence.surface(next.asking, next.working, next.liveVoice, hasCard)
        if (now.phone.bubbleAway) place.greeted = false
        if (!next.bubble) {
            presence.moments.over()
            place.resetPanelFlags()
            if (bubbleOut) { presence.closed(); listOf(bubbleWindow, panelWindow).forEach(windows::remove); bubbleOut = false; words() }
            return
        }
        place.within(under.room)
        if (!bubbleOut) {
            place.settle()
            place.panel(surface, presence.askingAtTop, askingNeedsIme)
            bubbleOut = windows.add(bubbleWindow, place.params) && windows.add(panelWindow, place.panelParams)
            if (!bubbleOut) return listOf(bubbleWindow, panelWindow).forEach(windows::remove)
            if (!place.greeted) { place.greeted = true; presence.moments.greet() }
        }
        place.panel(surface, presence.askingAtTop, askingNeedsIme)
        place.rest(next.look == PearState.Idle && surface == PanelSurface.Closed && !next.asking && !next.liveVoice && presence.moments.none, scope)
        words()
    }

    /** The glow and the cursor, while the turn acts on the phone. */
    private fun act(glow: PhoneOverlay.Glow) {
        val palette = appearancePalette(preferences.appearance.takeIf { preferences.loaded }, context.systemDark)
        val cursorBorder = (if (palette.kind == PaletteKind.Light) palette.surface else palette.textPrimary).toArgb()
        val cursorShadow = (if (palette.kind == PaletteKind.Light) palette.textPrimary else palette.background).toArgb()
        this.glow.show(glow, palette.accent.toArgb())
        cursor.show(glow, palette.accent.toArgb(), cursorBorder, cursorShadow)
    }

    /** The step's words are out while the turn works on the phone, and not while the bubble is dragged. */
    private fun words() {
        val now = snapshot ?: return
        val wanted = bubbleOut && !place.dragging && presence.surface(overlay.asking, overlay.working, overlay.liveVoice, hasAskingOverlayCard(now)) == PanelSurface.Working
        if (wanted == wordsOut) return
        if (wanted) wordsOut = windows.add(words, place.wordsParams) else { windows.remove(words); wordsOut = false }
    }

    /** The phone was turned, or its display changed: the bubble and its words where they belong now. Asked twice: the bars may follow a moment later. */
    private fun turned() {
        place.settle()
        if (wordsOut) windows.update(words, place.wordsParams)
    }

    /** Dropped on the target: put away with the glow, stopping what is under way. */
    private fun dropped(away: Boolean) {
        if (away) {
            control.close()
            if (overlay.working) control.stop()
            if (overlay.liveVoice) gateway.dispatch(LiveVoiceIntent.Stop) else gateway.dispatch(VoiceIntent.Silence)
            gateway.dispatch(PhoneIntent.ShowBubble(false))
            if (under.ground != PearGround.Abroad) gateway.dispatch(NoticeIntent.Tell(PhoneNotices.assistantHidden()))
        }
        show()
    }

    /** A touch outside the open panel closes it, and goes on to the app under it. */
    private fun outside(event: MotionEvent) {
        if (event.action == MotionEvent.ACTION_OUTSIDE) control.close()
    }

    private companion object {
        const val FRAME_MILLIS = 24L
        const val TOUCH_FRAME_MILLIS = 16L
        const val PLACE_PREFERENCES = "phone_bubble"
    }
}
