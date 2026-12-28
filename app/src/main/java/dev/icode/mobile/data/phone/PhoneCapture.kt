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
internal sealed interface PhoneCaptureResult {
    data class Success(val shot: PhoneShot) : PhoneCaptureResult
    data class Failed(val errorCode: Int, val reason: String) : PhoneCaptureResult
}

internal object PhoneCapture {
    @Volatile private var last = 0L

    suspend fun shot(service: PhoneService, annotate: ((Bitmap, Float) -> Unit)? = null, highDetail: Boolean = false): PhoneShot? =
        (shotResult(service, annotate, highDetail) as? PhoneCaptureResult.Success)?.shot

    suspend fun shotResult(
        service: PhoneService,
        annotate: ((Bitmap, Float) -> Unit)? = null,
        highDetail: Boolean = false,
    ): PhoneCaptureResult {
        val wait = INTERVAL_MILLIS - (SystemClock.uptimeMillis() - last)
        if (wait > 0) delay(wait)
        service.overlays?.hideForCapture()
        try {
            var outcome = take(service)
            if (outcome is TakeOutcome.Failure && outcome.errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                delay(INTERVAL_MILLIS)
                outcome = take(service)
            }
            if (outcome is TakeOutcome.Failure) {
                return PhoneCaptureResult.Failed(outcome.errorCode, describeError(outcome.errorCode))
            }
            val result = (outcome as TakeOutcome.Ok).screenshot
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
            } ?: return PhoneCaptureResult.Failed(-1, "Android returned an unreadable screenshot buffer")
            return try {
                PhoneCaptureResult.Success(shrink(full, annotate, highDetail))
            } finally {
                full.recycle()
            }
        } finally {
            withContext(NonCancellable) { service.overlays?.showAfterCapture() }
        }
    }

    fun describeError(errorCode: Int): String = when (errorCode) {
        AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW -> "the window is secure"
        AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> "Android screenshot rate limit was hit"
        AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> "accessibility screenshot permission is unavailable"
        else -> "Android screenshot failed (error $errorCode)"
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

    private sealed interface TakeOutcome {
        data class Ok(val screenshot: AccessibilityService.ScreenshotResult) : TakeOutcome
        data class Failure(val errorCode: Int) : TakeOutcome
    }

    private suspend fun take(service: AccessibilityService): TakeOutcome =
        suspendCancellableCoroutine { waiting ->
            service.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                service.mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        if (waiting.isActive) waiting.resume(TakeOutcome.Ok(screenshot)) else screenshot.hardwareBuffer.close()
                    }

                    override fun onFailure(errorCode: Int) {
                        if (waiting.isActive) waiting.resume(TakeOutcome.Failure(errorCode))
                    }
                },
            )
        }

    /** `AccessibilityService.ACCESSIBILITY_TAKE_SCREENSHOT_REQUEST_INTERVAL_TIMES_MS` (hidden): one capture per this. */
    private const val INTERVAL_MILLIS = 333L
}
