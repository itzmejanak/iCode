package dev.icode.mobile.data.phone

import android.graphics.PixelFormat
import android.view.View
import android.view.WindowManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A window of iCode's, one pixel wide, that has the focus for a moment (docs/phone-control-engine.md, C1): Android
 * lets only the app with the focus read the clipboard. It takes no touch and is no partner of the keyboard, so the
 * app under it keeps its open lists. Tried on the phone: 60 to 80 ms.
 */
internal object PhoneFocusWindow {
    /**
     * What [read] gives while the window has the focus; null when it did not get it. Not on `Main.immediate`: that goes
     * on inside Android's own call that tells of the focus, and a window taken away in there brings the app down.
     */
    suspend fun <T : Any> during(service: PhoneService, read: () -> T): T? = withContext(Dispatchers.Main) {
        val windows = service.getSystemService(WindowManager::class.java)
        val got = CompletableDeferred<Unit>()
        val view = object : View(service) {
            override fun onWindowFocusChanged(has: Boolean) {
                super.onWindowFocusChanged(has)
                if (has) got.complete(Unit)
            }
        }
        val flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
        windows.addView(view, WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT).apply { title = "iCode clipboard" })
        try {
            withTimeoutOrNull(FOCUS_MILLIS) { got.await() }?.let { read() }
        } finally {
            windows.removeViewImmediate(view)
        }
    }

    private const val FOCUS_MILLIS = 1_000L
}
