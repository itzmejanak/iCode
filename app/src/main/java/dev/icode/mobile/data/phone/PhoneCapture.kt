package dev.icode.mobile.data.phone

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.Display
import dev.icode.mobile.domain.phone.PhoneShot
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * A picture of the screen through accessibility (`takeScreenshot`, Android 11;
 * docs/voice-and-phone-control.md), made small for the model: JPEG, its longest side at most
 * [PhoneShot.MAX_SIDE]. Android allows one every 333 ms and none of a secure window; iCode's own
 * overlays are hidden for full-display capture on all API levels so the bubble and glow never
 * contaminate the picture and multi-window popups keep 1:1 display coordinates.
 */
internal object PhoneCapture {
    @Volatile private var last = 0L

    suspend fun shot(
        service: PhoneService,
        annotate: ((Bitmap, Float) -> Unit)? = null,
        highDetail: Boolean = false,
    ): PhoneShot? {
        val wait = INTERVAL_MILLIS - (SystemClock.uptimeMillis() - last)
        if (wait > 0) delay(wait)
        service.overlays?.hideForCapture()
        try {
            val result = take(service) ?: return null
            last = SystemClock.uptimeMillis()
            val full = try {
                val hardware = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                try {
                    hardware?.copy(Bitmap.Config.ARGB_8888, annotate != null)
                } finally {
                    hardware?.recycle()
                }
            } finally {
                result.hardwareBuffer.close()
            } ?: return null
            return try {
                shrink(full, annotate, highDetail)
            } finally {
                full.recycle()
            }
        } finally {
            withContext(NonCancellable) { service.overlays?.showAfterCapture() }
        }
    }

    /** [full] at the model's size, optionally drawn with [annotate] in memory, as JPEG. */
    fun shrink(full: Bitmap, annotate: ((Bitmap, Float) -> Unit)? = null, highDetail: Boolean = false): PhoneShot {
        val maxSide = if (highDetail) PhoneShot.MAX_SIDE_DETAIL else PhoneShot.MAX_SIDE
        val quality = if (highDetail) PhoneShot.QUALITY_DETAIL else PhoneShot.QUALITY
        val scale = PhoneShot.scaleFor(full.width, full.height, maxSide)
        val small = if (scale < 1f) {
            Bitmap.createScaledBitmap(full, (full.width * scale).toInt().coerceAtLeast(1), (full.height * scale).toInt().coerceAtLeast(1), true)
        } else if (annotate != null && !full.isMutable) {
            full.copy(Bitmap.Config.ARGB_8888, true)
        } else {
            full
        }
        return try {
            annotate?.invoke(small, scale)
            val jpeg = ByteArrayOutputStream().use { out ->
                small.compress(Bitmap.CompressFormat.JPEG, quality, out)
                out.toByteArray()
            }
            PhoneShot(jpeg, small.width, small.height, scale)
        } finally {
            if (small !== full) small.recycle()
        }
    }

    private suspend fun take(service: AccessibilityService): AccessibilityService.ScreenshotResult? =
        suspendCancellableCoroutine { waiting ->
            service.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                service.mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        if (waiting.isActive) waiting.resume(screenshot) else screenshot.hardwareBuffer.close()
                    }

                    // A secure window, or too soon: no picture, and the caller says so.
                    override fun onFailure(errorCode: Int) {
                        if (waiting.isActive) waiting.resume(null)
                    }
                },
            )
        }

    /** `AccessibilityService.ACCESSIBILITY_TAKE_SCREENSHOT_REQUEST_INTERVAL_TIMES_MS` (hidden): one capture per this. */
    private const val INTERVAL_MILLIS = 333L
}
