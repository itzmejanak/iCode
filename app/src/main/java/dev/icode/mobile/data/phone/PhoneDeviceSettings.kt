package dev.icode.mobile.data.phone

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.Settings
import android.view.Display
import android.view.Surface
import dev.icode.mobile.domain.phone.AudioStreamKind
import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.DeviceSettingsAction
import dev.icode.mobile.domain.phone.DeviceSettingsRequest
import dev.icode.mobile.domain.phone.DeviceSettingsResult
import dev.icode.mobile.domain.phone.DeviceStateSnapshot
import dev.icode.mobile.domain.phone.PhoneControlException
import dev.icode.mobile.domain.phone.PhoneErrorCode
import dev.icode.mobile.domain.phone.PhoneSettingsRules
import dev.icode.mobile.domain.phone.PhoneStepOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Real Android device-state reader and controlled settings mutator (`phone_settings`).
 * Respects `Settings.System.canWrite` and verifies every write via read-back.
 */
internal class PhoneDeviceSettings(context: Context) {
    private val app = context.applicationContext

    suspend fun execute(request: DeviceSettingsRequest): DeviceSettingsResult = withContext(Dispatchers.Main.immediate) {
        PhoneSettingsRules.validate(request)?.let { throw PhoneControlException(it) }
        when (request.action) {
            DeviceSettingsAction.Get -> DeviceSettingsResult("Device state snapshot", snapshot())
            DeviceSettingsAction.OpenWriteSettings -> openWriteSettings()
            DeviceSettingsAction.SetVolume -> setVolume(request.stream!!, request.percent!!)
            DeviceSettingsAction.SetBrightness -> setBrightness(request.percent, request.auto)
            DeviceSettingsAction.SetAutoRotate -> setAutoRotate(request.enabled!!)
        }
    }

    private fun openWriteSettings(): DeviceSettingsResult {
        val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.fromParts("package", app.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }
            .onFailure { fail(PhoneErrorCode.UNAVAILABLE, "Could not open Modify system settings") }
        return DeviceSettingsResult(
            summary = "Opened Modify system settings for ${app.packageName}",
            verified = false,
            note = "Grant 'Allow modifying system settings' and retry brightness/auto-rotate writes.",
        )
    }

    private fun setVolume(stream: AudioStreamKind, percent: Int): DeviceSettingsResult {
        val audio = app.getSystemService(AudioManager::class.java)
            ?: fail(PhoneErrorCode.UNAVAILABLE, "AudioManager is unavailable")
        val id = streamId(stream)
        val max = audio.getStreamMaxVolume(id)
        val target = PhoneSettingsRules.percentToVolumeIndex(percent, max)
        try {
            audio.setStreamVolume(id, target, 0)
        } catch (_: SecurityException) {
            fail(PhoneErrorCode.PERMISSION_DENIED, "Android blocked changing ${stream.label} volume (check Do Not Disturb)")
        }
        val actual = audio.getStreamVolume(id)
        val actualPct = PhoneSettingsRules.volumeIndexToPercent(actual, max)
        if (actual != target) {
            fail(PhoneErrorCode.VERIFY_FAILED, "${stream.label} volume read-back mismatch (expected $target/$max, got $actual/$max)")
        }
        return DeviceSettingsResult("Set ${stream.label} volume to $actualPct% ($actual/$max)", snapshot(), verified = true)
    }

    private fun setBrightness(percent: Int?, auto: Boolean?): DeviceSettingsResult {
        ensureWriteSettings()
        val cr = app.contentResolver
        if (auto != null) {
            val mode = if (auto) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, mode)
            val actualMode = runCatching { Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE) }.getOrNull()
            if (actualMode != mode) fail(PhoneErrorCode.VERIFY_FAILED, "Auto-brightness read-back mismatch")
        }
        if (percent != null) {
            if (auto == null) {
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            }
            val raw = PhoneSettingsRules.percentToRawBrightness(percent)
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, raw)
            val actual = runCatching { Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS) }.getOrNull()
            if (actual != null && kotlin.math.abs(actual - raw) > 3) {
                fail(PhoneErrorCode.VERIFY_FAILED, "Brightness read-back mismatch (expected $raw, got $actual)")
            }
        }
        return DeviceSettingsResult("Updated display brightness", snapshot(), verified = true)
    }

    private fun setAutoRotate(enabled: Boolean): DeviceSettingsResult {
        ensureWriteSettings()
        val value = if (enabled) 1 else 0
        Settings.System.putInt(app.contentResolver, Settings.System.ACCELEROMETER_ROTATION, value)
        val actual = runCatching { Settings.System.getInt(app.contentResolver, Settings.System.ACCELEROMETER_ROTATION) }.getOrNull()
        if (actual != value) fail(PhoneErrorCode.VERIFY_FAILED, "Auto-rotate read-back mismatch")
        return DeviceSettingsResult("Set auto-rotate to ${if (enabled) "on" else "off"}", snapshot(), verified = true)
    }

    private fun ensureWriteSettings() {
        if (!Settings.System.canWrite(app)) {
            throw PhoneControlException(
                PhoneStepOutcome.Error(
                    code = PhoneErrorCode.PERMISSION_DENIED,
                    message = "Modify system settings (WRITE_SETTINGS) is not granted for ${app.packageName}",
                    layer = ControlLayer.Internal,
                    recovery = "Call phone_settings with action=open_write_settings and ask the user to grant it",
                ),
            )
        }
    }

    private fun snapshot(): DeviceStateSnapshot {
        val batteryIntent = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
        val pct = if (level >= 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL || plugged != 0
        val pluggedLabel = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "ac"
            BatteryManager.BATTERY_PLUGGED_USB -> "usb"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"
            else -> if (charging) "other" else "none"
        }
        val tempC = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?.takeIf { it != Int.MIN_VALUE }?.let { it / 10f }

        val power = app.getSystemService(PowerManager::class.java)
        val audio = app.getSystemService(AudioManager::class.java)
        val ringer = when (audio?.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> "normal"
            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            AudioManager.RINGER_MODE_SILENT -> "silent"
            else -> "unknown"
        }
        val volumes = if (audio != null) {
            AudioStreamKind.entries.associate { s ->
                val id = streamId(s)
                s.id to PhoneSettingsRules.volumeIndexToPercent(audio.getStreamVolume(id), audio.getStreamMaxVolume(id))
            }
        } else emptyMap()

        val display = app.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
        val rotation = when (display?.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        val cr = app.contentResolver
        val rawBright = runCatching { Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS) }.getOrNull()
        val autoBright = runCatching { Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC }.getOrNull()
        val autoRotate = runCatching { Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION) == 1 }.getOrNull()
        val airplane = runCatching { Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON) == 1 }.getOrNull()
        val wifi = runCatching { Settings.Global.getInt(cr, Settings.Global.WIFI_ON) != 0 }.getOrNull()

        return DeviceStateSnapshot(
            batteryPercent = pct,
            charging = charging,
            pluggedType = pluggedLabel,
            batteryTempC = tempC,
            powerSaveMode = power?.isPowerSaveMode == true,
            screenInteractive = power?.isInteractive ?: true,
            brightnessPercent = rawBright?.let(PhoneSettingsRules::rawBrightnessToPercent),
            autoBrightness = autoBright,
            autoRotate = autoRotate,
            rotationDegrees = rotation,
            ringerMode = ringer,
            volumesPercent = volumes,
            airplaneMode = airplane,
            wifiEnabled = wifi,
            canWriteSettings = Settings.System.canWrite(app),
            displayWidthPx = display?.mode?.physicalWidth ?: 0,
            displayHeightPx = display?.mode?.physicalHeight ?: 0,
            displayRefreshHz = display?.refreshRate,
        )
    }

    private fun streamId(stream: AudioStreamKind): Int = when (stream) {
        AudioStreamKind.Music -> AudioManager.STREAM_MUSIC
        AudioStreamKind.Ring -> AudioManager.STREAM_RING
        AudioStreamKind.Notification -> AudioManager.STREAM_NOTIFICATION
        AudioStreamKind.Alarm -> AudioManager.STREAM_ALARM
        AudioStreamKind.Call -> AudioManager.STREAM_VOICE_CALL
    }

    private fun fail(code: PhoneErrorCode, message: String): Nothing =
        throw PhoneControlException(PhoneStepOutcome.Error(code, message, ControlLayer.Internal))
}
