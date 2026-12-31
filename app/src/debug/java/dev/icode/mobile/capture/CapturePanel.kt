package dev.icode.mobile.capture

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.Gravity
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ComposeView
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.WorkspacePreferences
import dev.icode.mobile.domain.phone.PearGround
import dev.icode.mobile.domain.phone.PhoneOverlay
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.LocalWorkspacePreferences
import dev.icode.mobile.ui.LocalWorkspacePreferencesRepository
import dev.icode.mobile.ui.phone.PanelActions
import dev.icode.mobile.ui.phone.PanelView
import dev.icode.mobile.ui.phone.PearTheme
import dev.icode.mobile.ui.phone.PhonePanelWindow
import dev.icode.mobile.ui.phone.PhonePresence
import dev.icode.mobile.ui.screens.tools.AssistantPickers

/** The floating panel over the page that is pictured, blurred: "panel-…" is a state of [CaptureVoice] in it. Its buttons do nothing. */
internal object CapturePanel {
    private const val PREFIX = "panel-"
    private const val BLUR_DP = 9f

    fun snapshot(of: ICodeSnapshot, name: String): ICodeSnapshot? {
        if (!name.startsWith(PREFIX)) return null
        val state = CaptureVoice.snapshot(of, name.removePrefix(PREFIX)) ?: return null
        return state.copy(voice = state.voice.copy(heard = state.voice.heard?.copy(from = VoiceFrom.Bubble)), phone = state.phone.copy(service = true, bubble = true))
    }

    /** Puts it over [activity]'s page, once that is there. */
    fun over(activity: ComponentActivity, name: String?, now: ICodeSnapshot, gateway: CaptureGateway, preferences: CapturePreferences) {
        if (name?.startsWith(PREFIX) != true) return
        val overlay = PhoneOverlay.of(now, PearGround.Abroad, looking = false)
        val presence = PhonePresence().apply { if (!overlay.liveVoice) opened() }
        val view = PanelView(presence.surface(asking = false, working = false, liveVoice = overlay.liveVoice), overlay, now, presence, come = true, inICode = false)
        val look = WorkspacePreferences(appearance = preferences.appearance)
        val panel = ComposeView(activity).apply {
            setContent {
                PearTheme(look) {
                    CompositionLocalProvider(
                        LocalICodeSnapshot provides now,
                        LocalICodeGateway provides gateway,
                        LocalWorkspacePreferences provides look,
                        LocalWorkspacePreferencesRepository provides preferences,
                    ) { PhonePanelWindow(view, nothing) }
                }
            }
        }
        activity.window.decorView.post {
            blur(activity)
            activity.addContentView(panel, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        }
    }

    /** The page under it is only a ground: blurred, what floats is what one looks at. Android can since 12. */
    private fun blur(activity: ComponentActivity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val radius = BLUR_DP * activity.resources.displayMetrics.density
        activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)?.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
    }

    private val nothing = PanelActions(
        dispatch = {}, send = {}, retry = {}, editMessage = {}, listen = {}, type = {}, talk = {}, stop = {}, close = {}, showApp = {}, open = {},
        toggleAdd = {}, openModel = {}, openChats = {}, openInICode = {}, openFileInEditor = {}, openDiffInICode = {}, openTerminalSession = {},
        providers = {}, agents = {}, settings = {}, persistDraft = {}, allow = {}, dismissPermission = {}, turnOnPhone = {}, answer = {},
        helpVoice = { _, _ -> }, pickers = AssistantPickers({}, {}, null),
    )
}
