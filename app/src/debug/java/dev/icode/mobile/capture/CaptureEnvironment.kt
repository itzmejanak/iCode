package dev.icode.mobile.capture

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.compositionContext
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.icode.mobile.domain.AppTheme
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.CaptureState

/**
 * How `tools/capture-screens.py` starts iCode: `--es capture_route <Route>`
 * opens that screen; with `--ez capture true` it is drawn from [CaptureFixtures]
 * instead of the device, `--es capture_case <name>` in one of its states ([CapturePages], [CaptureVoice], [CaptureService]; [CapturePanel]'s and [CaptureKit]'s are over it)
 * `--es capture_theme dark`, `light` or `amoled` in that theme, and `--es capture_look large` with larger text.
 * Debug builds only; the release twin answers null.
 */
object CaptureEnvironment {
    fun requestedRoute(intent: Intent): Route? =
        intent.getStringExtra(EXTRA_ROUTE)?.let { name -> Route.entries.firstOrNull { it.name == name } }

    /** Captures that are open; while there is one, nothing in iCode moves. */
    private var open = 0

    fun state(activity: ComponentActivity): CaptureState? {
        val asked = activity.intent
        if (!asked.getBooleanExtra(EXTRA_CAPTURE, false)) return null
        still(activity)
        CapturePicture.offer(activity)
        val case = asked.getStringExtra(EXTRA_CASE)
        val now = fixture(case)
        val gateway = CaptureGateway(now)
        val preferences = CapturePreferences(theme(asked.getStringExtra(EXTRA_THEME)), asked.getStringExtra(EXTRA_LOOK))
        CapturePanel.over(activity, case, now, gateway, preferences)
        CaptureKit.over(activity, case, now, gateway, preferences)
        return CaptureState(gateway, preferences)
    }

    private fun theme(name: String?) = if (name == null) AppTheme.Dark else AppTheme.entries.first { it.name.equals(name, ignoreCase = true) }

    /** An unknown state is refused: a picture of another one would pass for it. */
    private fun fixture(case: String?): ICodeSnapshot {
        val base = CaptureFixtures.snapshot()
        if (case == null) return base
        return requireNotNull(listOf(CapturePages::snapshot, CaptureVoice::snapshot, CaptureService::snapshot, CapturePanel::snapshot, CaptureKit::snapshot).firstNotNullOfOrNull { it(base, case) }) { "No capture state $case" }
    }

    /** As with Android's animations off, for this process and only while a capture is open: two pictures of one page are then the same. */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun still(activity: ComponentActivity) {
        val usual = Settings.Global.getFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        open++
        scale(0f)
        val page = activity.window.decorView
        page.compositionContext = page.createLifecycleAwareWindowRecomposer(object : MotionDurationScale { override val scaleFactor = 0f }, activity.lifecycle)
        activity.lifecycle.addObserver(LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_DESTROY && --open == 0) scale(usual) })
    }

    @SuppressLint("SoonBlockedPrivateApi", "DiscouragedPrivateApi", "PrivateApi")
    private fun scale(to: Float) {
        runCatching { ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, to) }
            .onFailure { Log.w("iCodeCapture", "The pictures will move", it) }
    }

    private const val EXTRA_ROUTE = "capture_route"
    private const val EXTRA_CAPTURE = "capture"
    private const val EXTRA_CASE = "capture_case"
    private const val EXTRA_THEME = "capture_theme"
    private const val EXTRA_LOOK = "capture_look"
}
