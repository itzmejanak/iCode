package dev.icode.mobile.ui.phone

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.icode.mobile.data.phone.PhoneStage
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneCue
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhoneOverlay
import dev.icode.mobile.domain.phone.PhonePoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns the on-demand [PhoneCursorView] overlay window and the transient [activeKey] shown inside the
 * Acting Bubble when the agent triggers Android navigation keys (Back, Home, Recents, Notifications,
 * Quick Settings). Attached to [WindowManager] only while hands-off phone work is active, hidden for
 * every screenshot across API 30–36 & Shizuku, and removed completely when idle.
 */
internal class PhoneCursorOverlay(
    context: Context,
    private val windows: OverlayWindows,
    private val scope: CoroutineScope,
) : PhoneStage {
    private val view = PhoneCursorView(context)
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        fitInsetsTypes = 0
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        title = "iCode cursor"
    }

    private var glow = PhoneOverlay.Glow.Off
    private var attached = false
    private var captureHides = 0
    private var keyJob: Job? = null

    /** Transient Android navigation key reflected inside the Acting Bubble icon; null for normal acting. */
    var activeKey by mutableStateOf<PhoneKey?>(null)
        private set

    fun show(nextGlow: PhoneOverlay.Glow, accent: Int, border: Int, shadow: Int) {
        glow = nextGlow
        view.setColors(accent, border, shadow)
        when (nextGlow) {
            PhoneOverlay.Glow.Off -> {
                clearActiveKey()
                if (attached) {
                    view.fadeOut {
                        if (glow == PhoneOverlay.Glow.Off) detachWindow()
                    }
                }
            }
            PhoneOverlay.Glow.Dim -> view.setDimmed(true)
            PhoneOverlay.Glow.On -> view.setDimmed(false)
        }
    }

    fun hide() {
        glow = PhoneOverlay.Glow.Off
        captureHides = 0
        clearActiveKey()
        view.resetState()
        detachWindow()
    }

    /** Starts the smooth Bezier glide non-blockingly so real-time visuals never stall action execution. */
    override suspend fun approach(target: PhonePoint, bounds: PhoneBounds?) = withContext(Dispatchers.Main.immediate) {
        if (glow == PhoneOverlay.Glow.Off || !windows.usable) return@withContext
        clearActiveKey()
        if (!ensureAttached()) return@withContext
        view.approach(target, bounds) {}
    }

    override fun cue(cue: PhoneCue) {
        scope.launch(Dispatchers.Main.immediate) { applyCue(cue) }
    }

    /** Toggles cursor capture-hiding on the Main thread without adding a separate frame sleep. */
    fun setCaptureHidden(hidden: Boolean) {
        if (hidden) {
            captureHides++
            if (captureHides == 1 && attached) view.visibility = View.INVISIBLE
        } else {
            captureHides = (captureHides - 1).coerceAtLeast(0)
            if (captureHides == 0 && attached) view.visibility = View.VISIBLE
        }
    }

    override suspend fun hideForCapture() = withContext(Dispatchers.Main.immediate) {
        setCaptureHidden(true)
        if (captureHides == 1 && attached) delay(CAPTURE_FRAME_MILLIS)
    }

    override suspend fun showAfterCapture() = withContext(Dispatchers.Main.immediate) {
        setCaptureHidden(false)
    }

    private fun applyCue(cue: PhoneCue) {
        if (glow == PhoneOverlay.Glow.Off && cue !is PhoneCue.Rest) return
        when (cue) {
            is PhoneCue.Approach -> {
                clearActiveKey()
                if (ensureAttached()) view.approach(cue.target, cue.bounds) {}
            }
            is PhoneCue.Tap -> {
                clearActiveKey()
                if (ensureAttached()) view.tap(cue.at, cue.bounds, cue.holdMillis)
            }
            is PhoneCue.Swipe -> {
                clearActiveKey()
                if (ensureAttached()) view.swipe(cue.from, cue.to, cue.durationMillis)
            }
            is PhoneCue.Type -> {
                clearActiveKey()
                if (ensureAttached()) view.type(cue.bounds)
            }
            is PhoneCue.SystemKey -> {
                showActiveKey(cue.key)
                if (attached) view.rest()
            }
            PhoneCue.Rest -> {
                if (attached) view.rest()
            }
        }
    }

    private fun showActiveKey(key: PhoneKey) {
        keyJob?.cancel()
        activeKey = key
        keyJob = scope.launch(Dispatchers.Main.immediate) {
            delay(KEY_ICON_MILLIS)
            if (activeKey == key) activeKey = null
        }
    }

    private fun clearActiveKey() {
        keyJob?.cancel()
        keyJob = null
        activeKey = null
    }

    private fun ensureAttached(): Boolean {
        if (attached) return true
        if (!windows.usable) return false
        view.visibility = if (captureHides > 0) View.INVISIBLE else View.VISIBLE
        attached = windows.add(view, params)
        return attached
    }

    private fun detachWindow() {
        if (!attached) return
        attached = false
        windows.remove(view)
    }

    private companion object {
        const val CAPTURE_FRAME_MILLIS = 16L
        const val KEY_ICON_MILLIS = 900L
    }
}
