package dev.icode.mobile.ui.phone

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.icode.mobile.data.phone.PhoneOverlayHost
import dev.icode.mobile.data.phone.PhoneService
import dev.icode.mobile.data.runtime.TerminalSessionManager
import dev.icode.mobile.data.settings.AndroidWorkspacePreferencesRepository
import dev.icode.mobile.data.workspace.ICodeProcess
import dev.icode.mobile.designsystem.IcodeSheetHost
import dev.icode.mobile.designsystem.IcodeTheme
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.PhoneIntent
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.WorkspacePreferences
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.domain.phone.PhoneOverlay
import dev.icode.mobile.domain.phone.PhoneOverlay.Look
import dev.icode.mobile.ui.FileViewerHost
import dev.icode.mobile.ui.FileViewerState
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.appearancePalette
import dev.icode.mobile.ui.systemDark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The glow, the bubble and the floating panel over every app (docs/voice-and-phone-control.md; the panel
 * the owner's design, 2026-12-03), in the phone service's own trusted windows: no "draw over other apps"
 * permission, and no touch of the screen blocked but where they are. One bubble, docked on an edge, in
 * a window of its own; the panel in another at the bottom, by the keyboard, so neither moves the other.
 * A tap on the bubble opens the panel ([PanelControl]); only the bubble drags, docking on the nearest
 * edge, or put away on the target. A turn that acts on the phone works hands-off ([PhonePresence]): the
 * panel gives way before its first act ([clearScreen]), and once it is done the user sees the app with
 * a note, or the panel with the answer ([finish]).
 */
internal class PhoneOverlays(private val service: PhoneService) : PhoneOverlayHost {
    private val gateway = ICodeProcess.attach(service)
    private val windows = OverlayWindows(service.getSystemService(WindowManager::class.java)) { putAway() }
    private val scope = MainScope()
    private val glow = PhoneGlow(service, windows)
    private val presence = PhonePresence()
    private val viewer = FileViewerState()

    private var snapshot by mutableStateOf<ICodeSnapshot?>(null)
    private var onScreen = false
    private var preferences by mutableStateOf(WorkspacePreferences(workspaceLocation = null, loaded = false))
    private var overlay by mutableStateOf(PhoneOverlay(bubble = false, glow = PhoneOverlay.Glow.Off, look = Look.Idle, working = false, asking = false, step = null))
    private var overTarget by mutableStateOf(false)
    private var bubbleOut = false
    private var targetOut = false

    private val control = PanelControl(service, gateway, presence, scope, now = { snapshot }, overlay = { overlay }, show = ::show)
    private val owner = OverlayOwner(onBack = control::close)

    /** Where the finger is on the screen, as the bubble's window last heard it: a drag follows it there. */
    private var finger = 0f to 0f
    private val bubble = ComposeView(service)
    private val bubbleWindow = OverlayFrame(service, touched = { finger = it.rawX to it.rawY }).apply { addView(bubble) }
    private val panel = ComposeView(service)
    private val panelWindow = OverlayFrame(service, back = owner.onBackPressedDispatcher::onBackPressed, touched = ::outside).apply { addView(panel) }
    private val target = ComposeView(service)
    private val place = BubblePlacement(
        windows, bubbleWindow, panelWindow, service.resources.displayMetrics.density, service.getSharedPreferences(PLACE_PREFERENCES, Context.MODE_PRIVATE),
    )

    init {
        owner.start()
        // On each window's root: Compose looks for them there, not on a view inside it.
        listOf(bubbleWindow, panelWindow, target).forEach {
            it.setViewTreeLifecycleOwner(owner)
            it.setViewTreeSavedStateRegistryOwner(owner)
            it.setViewTreeOnBackPressedDispatcherOwner(owner)
        }
        bubble.setContent { Themed { if (snapshot != null) PhoneBubble(BubbleView(overlay, presence.open, place.tucked), BubbleActions(control::tap, ::drag, ::dropped)) } }
        panel.setContent { Themed { snapshot?.let { PanelContent(it) } } }
        target.setContent { Themed { PhoneBubbleTarget(overlay.working, overTarget) } }
        val visible = TerminalSessionManager.get(service).screenVisible
        val appearance = AndroidWorkspacePreferencesRepository(service).values(null)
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
        // The Done note shows for a moment, then the bubble alone again.
        scope.launch {
            snapshotFlow { presence.note }.collectLatest { note ->
                if (note == null) return@collectLatest
                delay(NOTE_MILLIS)
                presence.noted()
                show()
            }
        }
    }

    override fun detach() {
        putAway()
        owner.stop()
        ICodeProcess.detach()
    }

    /** Every window gone and nothing shown again; safe twice, and for a window never added. Also what a revoked token ([OverlayWindows]) does, before [detach]. */
    private fun putAway() {
        scope.cancel()
        glow.hide()
        place.drop(away = true)
        listOf(bubbleWindow, panelWindow, target).forEach(windows::remove)
        bubbleOut = false
        targetOut = false
        // A turn waiting on the user's look goes on: there is no panel left to close.
        presence.closed()
    }

    override suspend fun hideForCapture() = withContext(Dispatchers.Main) {
        glow.capture(hidden = true)
        listOf(bubbleWindow, panelWindow).forEach { it.visibility = View.INVISIBLE }
        // A frame for the windows to be drawn without them.
        delay(FRAME_MILLIS)
    }

    override suspend fun showAfterCapture() = withContext(Dispatchers.Main) {
        glow.capture(hidden = false)
        listOf(bubbleWindow, panelWindow).forEach { it.visibility = View.VISIBLE }
    }

    override suspend fun clearScreen() = withContext(Dispatchers.Main) { control.clearScreen() }

    override fun finish(what: PhoneFinish) = control.finish(what)

    @Composable
    private fun PanelContent(now: ICodeSnapshot) {
        val view = PanelView(presence.surface(overlay.asking, overlay.working), overlay, now, presence)
        CompositionLocalProvider(LocalICodeSnapshot provides now, LocalICodeGateway provides gateway, LocalOnBackPressedDispatcherOwner provides owner) {
            // The panel at the bottom whatever its window grows to: a sheet's or a picture's whole screen.
            Box(contentAlignment = Alignment.BottomCenter) {
                FileViewerHost(viewer) { IcodeSheetHost(Alignment.BottomCenter) { PhonePanelWindow(view, control.actions) } }
            }
        }
    }

    private fun show() {
        val now = snapshot ?: return
        val next = PhoneOverlay.of(now.assistant, now.voice, now.phone, onScreen, presence.looking, now.mcp.question)
        overlay = next
        glow.show(next.glow, appearancePalette(preferences.appearance.takeIf { preferences.loaded }, service.systemDark).accent.toArgb())
        if (!windows.usable) return
        if (next.bubble && !bubbleOut) {
            // Both or neither: half a window is none.
            bubbleOut = windows.add(bubbleWindow, place.params) && windows.add(panelWindow, place.panelParams)
            if (!bubbleOut) return listOf(bubbleWindow, panelWindow).forEach(windows::remove)
        } else if (!next.bubble && bubbleOut) {
            presence.closed()
            listOf(bubbleWindow, panelWindow).forEach(windows::remove)
            bubbleOut = false
        }
        val surface = presence.surface(next.asking, next.working)
        place.panel(surface)
        place.rest(next.look == Look.Idle && surface == PanelSurface.Closed && !next.asking, scope)
    }

    /** The bubble dragged: it follows the finger, and the target to put it away shows at the top. */
    private fun drag() {
        place.dragTo(finger.first, finger.second)
        overTarget = place.overTarget()
        if (!targetOut && windows.add(target, place.targetParams)) targetOut = true
    }

    /** Let go: on the target at the top, put away — and a turn at work stopped, the voice silenced — else docked on the nearest edge. */
    private fun dropped() {
        if (!place.dragging) return
        if (targetOut) {
            windows.remove(target)
            targetOut = false
        }
        place.drop(away = overTarget)
        if (overTarget) {
            overTarget = false
            control.close()
            if (overlay.working) control.stop()
            gateway.dispatch(VoiceIntent.Silence)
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
        IcodeTheme(palette = appearancePalette(appearance, isSystemInDarkTheme()), uiTextScalePercent = appearance?.uiTextScalePercent ?: 100, content = content)
    }

    private companion object {
        const val FRAME_MILLIS = 50L

        /** How long the Done note shows. */
        const val NOTE_MILLIS = 5_000L

        /** Where the bubble was last docked, kept for the next time it shows. */
        const val PLACE_PREFERENCES = "phone_bubble"
    }
}
