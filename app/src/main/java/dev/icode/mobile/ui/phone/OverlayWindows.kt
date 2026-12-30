package dev.icode.mobile.ui.phone

import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.window.OnBackInvokedDispatcher
import dev.icode.mobile.data.log.BackendLog

/**
 * The window manager as the phone service's overlays may use it (docs/voice-and-phone-control.md).
 *
 * Their windows are `TYPE_ACCESSIBILITY_OVERLAY`, which Android allows only through the token of the
 * accessibility connection. That token is the user's to take back: turning phone control off in
 * Settings, or the service turning itself off, revokes it at once, while the service hears of it —
 * `onUnbind`, which detaches the overlays — a moment later. In between, the assistant's state may
 * still change on the main thread, and adding a window then throws `BadTokenException` ("token null is
 * not valid"), which nothing in the overlays can have prevented and which would end the app.
 *
 * So adding a window is a thing that can fail, here and only here: a revoked token is told once, to
 * [revoked], which puts the overlays away; from then on every call is a no-op, until the service
 * connects again and makes new overlays.
 */
internal class OverlayWindows(val manager: WindowManager, val type: Int = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, private val revoked: () -> Unit) {
    /** False once Android has taken the token back. */
    var usable = true
        private set

    /** The views that have a window now. One just added has it before Android has drawn, or even attached, anything. */
    private val out = mutableSetOf<View>()

    /** A window as large as what is in it, with [flags], free of the bars. */
    fun params(flags: Int) = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type, flags, PixelFormat.TRANSLUCENT).apply {
        fitInsetsTypes = 0
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    /** [view] in a window of [params]; false when it was not added, because the token is gone. */
    fun add(view: View, params: WindowManager.LayoutParams): Boolean {
        if (!usable) return false
        return try {
            manager.addView(view, params)
            out += view
            true
        } catch (gone: WindowManager.BadTokenException) {
            revoke(gone)
            false
        } catch (gone: WindowManager.InvalidDisplayException) {
            revoke(gone)
            false
        }
    }

    /** [view]'s window put away, if it is one: never an error, whether or not it was ever added. */
    fun remove(view: View) {
        out -= view
        runCatching { manager.removeViewImmediate(view) }
    }

    /** [view]'s window laid out again as [params], while it has one. */
    fun update(view: View, params: WindowManager.LayoutParams) {
        if (!usable || view !in out) return
        try {
            manager.updateViewLayout(view, params)
        } catch (gone: WindowManager.BadTokenException) {
            revoke(gone)
        } catch (notThere: IllegalArgumentException) {
            // Put away meanwhile: nothing to lay out.
        }
    }

    private fun revoke(cause: Exception) {
        if (!usable) return
        usable = false
        BackendLog.w(TAG, "The pear's windows lost their token (${cause.javaClass.simpleName}): the overlays are put away")
        revoked()
    }

    private companion object {
        const val TAG = "PhoneOverlays"
    }
}

/**
 * An overlay window's root, telling [touched] each touch before its content has it: where the finger
 * is on the screen (`rawX`, `rawY`), which a window moved under it does not change. Back, which no
 * activity hears for it, goes to [back]: as a key, and since Android 16 as a call of its own. [changed] is told when the phone was turned or its display changed.
 */
internal class OverlayFrame(
    context: Context,
    private val canHandleBack: () -> Boolean = { false },
    private val back: (() -> Unit)? = null,
    private val touched: (MotionEvent) -> Unit = {},
    private val changed: () -> Unit = {},
) : FrameLayout(context) {
    /** Each time it is added its window is a new one, with a dispatcher of its own. */
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (back == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return
        findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { if (canHandleBack()) back.invoke() }
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        changed()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        touched(event)
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        dispatchOverlayBack(event.keyCode, event.action, event.isCanceled, canHandleBack) { back?.invoke() } ?: super.dispatchKeyEvent(event)
}

/** Shared Back-key interception rule: passes through (`false`) whenever no active overlay owns Back. */
internal fun dispatchOverlayBack(keyCode: Int, action: Int, canceled: Boolean, canHandleBack: () -> Boolean, back: () -> Unit): Boolean? {
    if (keyCode != KeyEvent.KEYCODE_BACK) return null
    if (!canHandleBack()) return false
    if (action == KeyEvent.ACTION_UP && !canceled) back()
    return true
}
