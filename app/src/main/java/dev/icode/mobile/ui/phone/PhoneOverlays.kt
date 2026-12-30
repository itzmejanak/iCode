package dev.icode.mobile.ui.phone

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.foundation.isSystemInDarkTheme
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
import dev.icode.mobile.data.phone.PhoneService
import dev.icode.mobile.data.phone.PhoneStage
import dev.icode.mobile.data.runtime.TerminalSessionManager
import dev.icode.mobile.data.settings.AndroidWorkspacePreferencesRepository
import dev.icode.mobile.data.workspace.ICodeProcess
import dev.icode.mobile.designsystem.IcodeTheme
import dev.icode.mobile.designsystem.PaletteKind
import dev.icode.mobile.domain.ICodeEffect
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.LiveVoiceIntent
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.PhoneIntent
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.WorkspacePreferences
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

/** The glow, the bubble and the floating panel over every app (docs/voice-and-phone-control.md). */
internal class PhoneOverlays(private val service: PhoneService) : PhoneOverlayHost {
    private val gateway = ICodeProcess.attach(service)
    private val preferencesRepo = AndroidWorkspacePreferencesRepository(service)
    private val windows = OverlayWindows(service.getSystemService(WindowManager::class.java)) { putAway() }
    private val scope = MainScope()
    private val glow = PhoneGlow(service, windows)
    private val cursor = PhoneCursorOverlay(service, windows, scope)
    private val presence = PhonePresence()

    override val stage: PhoneStage get() = cursor

    private var snapshot by mutableStateOf<ICodeSnapshot?>(null)
    private var onScreen = false
    private var preferences by mutableStateOf(WorkspacePreferences(workspaceLocation = null, loaded = false))
    private var overlay by mutableStateOf(PhoneOverlay(bubble = false, glow = PhoneOverlay.Glow.Off, look = PearState.Idle, working = false, asking = false, step = null))
    private var bubbleOut = false
    private var wordsOut = false
    private var lastHandsOffActing = false

    private val control = PanelControl(service, gateway, presence, scope, now = { snapshot }, overlay = { overlay }, away = { !onScreen }, show = ::show)
    private val owner = OverlayOwner(onBack = control::back)
    private val bubble = ComposeView(service)
    private val bubbleWindow = OverlayFrame(service, touched = { drag.finger = it.rawX to it.rawY }, changed = { turned(); bubble.post(::turned) }).apply { addView(bubble) }
    private val panel = ComposeView(service)
    private val panelWindow = OverlayFrame(service, canHandleBack = { presence.open || (presence.handsOff && askingCardNeedsIme(snapshot)) }, back = owner.onBackPressedDispatcher::onBackPressed, touched = ::outside).apply { addView(panel) }
    private val words = ComposeView(service)
    private val place = BubblePlacement(windows, bubbleWindow, panelWindow, service.getSharedPreferences(PLACE_PREFERENCES, Context.MODE_PRIVATE))
    private val drag: BubbleDrag = BubbleDrag(windows, place, ComposeView(service), ::dropped)

    init {
        owner.start()
        listOf(bubbleWindow, panelWindow, words, drag.target).forEach {
            it.setViewTreeLifecycleOwner(owner)
            it.setViewTreeSavedStateRegistryOwner(owner)
            it.setViewTreeOnBackPressedDispatcherOwner(owner)
        }
        bubble.setContent {
            Themed {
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
        words.setContent { Themed { BubbleWords(overlay.step?.takeIf { it.isNotBlank() } ?: "Working…", place.spot.edge == BubbleEdge.Bottom, place::wordsLeft) } }
        panel.setContent { Themed { snapshot?.let { PanelContent(it) } } }
        drag.target.setContent { Themed { PhoneBubbleTarget(overlay.working, drag.overTarget) } }
        val visible = TerminalSessionManager.get(service).screenVisible
        val appearance = preferencesRepo.values(null)
        scope.launch {
            combine(gateway.snapshot, visible, appearance) { snapshot, front, prefs -> Triple(snapshot, front, prefs) }.collect { (next, front, prefs) ->
                if (snapshot == null) control.began(next)
                snapshot = next
                onScreen = front
                preferences = prefs
                control.update(next)
                show()
            }
        }
        // Handle background-triggered share and on-demand Android permission effects when iCode is away (#73).
        scope.launch {
            gateway.effects.collect { effect ->
                if (!onScreen) control.handleBackgroundEffect(effect)
            }
        }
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
        if (lastHandsOffActing) { lastHandsOffActing = false; service.setTurnKeyboardSuppressed(false) }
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
        val next = PhoneOverlay.of(now.assistant, now.voice, now.phone, onScreen, presence.looking, now.mcp.question, now.codingAgents.pendingActions.isNotEmpty(), now.codingAgents.runningCommands.isNotEmpty())
        overlay = next
        val handsOffActing = now.assistant.turn?.onPhone == true && !next.asking && !presence.open && !presence.looking
        if (handsOffActing != lastHandsOffActing) { lastHandsOffActing = handsOffActing; service.setTurnKeyboardSuppressed(handsOffActing) }
        val palette = appearancePalette(preferences.appearance.takeIf { preferences.loaded }, service.systemDark)
        val cursorBorder = (if (palette.kind == PaletteKind.Light) palette.surface else palette.textPrimary).toArgb()
        val cursorShadow = (if (palette.kind == PaletteKind.Light) palette.textPrimary else palette.background).toArgb()
        glow.show(next.glow, palette.accent.toArgb())
        cursor.show(next.glow, palette.accent.toArgb(), cursorBorder, cursorShadow)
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
        }
        show()
    }

    /** A touch outside the open panel closes it, and goes on to the app under it. */
    private fun outside(event: MotionEvent) {
        if (event.action == MotionEvent.ACTION_OUTSIDE) control.close()
    }

    @Composable
    private fun Themed(content: @Composable () -> Unit) {
        val appearance = preferences.appearance.takeIf { preferences.loaded }
        IcodeTheme(
            palette = appearancePalette(appearance, isSystemInDarkTheme()),
            uiTextScalePercent = appearance?.uiTextScalePercent ?: 100,
            compactLayout = appearance?.compactLayout ?: true,
            borderLines = appearance?.borderLines ?: true,
            content = content,
        )
    }

    private companion object {
        const val FRAME_MILLIS = 24L
        const val TOUCH_FRAME_MILLIS = 16L
        const val PLACE_PREFERENCES = "phone_bubble"
    }
}
