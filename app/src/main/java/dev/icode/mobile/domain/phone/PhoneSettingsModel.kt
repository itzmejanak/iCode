package dev.icode.mobile.domain.phone

/** Supported actions for `phone_settings` (Settings & Device State). */
enum class DeviceSettingsAction(val id: String) {
    Get("get"),
    SetVolume("set_volume"),
    SetBrightness("set_brightness"),
    SetAutoRotate("set_auto_rotate"),
    OpenWriteSettings("open_write_settings"),
    ;

    val isWrite: Boolean get() = this == SetVolume || this == SetBrightness || this == SetAutoRotate

    companion object {
        fun fromId(raw: String): DeviceSettingsAction? = entries.firstOrNull { it.id == raw.trim().lowercase() }
    }
}

/** Supported Android audio streams mapped to `AudioManager.STREAM_*`. */
enum class AudioStreamKind(val id: String, val label: String) {
    Music("music", "Media"),
    Ring("ring", "Ring"),
    Notification("notification", "Notification"),
    Alarm("alarm", "Alarm"),
    Call("call", "Voice call"),
    ;

    companion object {
        fun fromId(raw: String): AudioStreamKind? = when (raw.trim().lowercase()) {
            "media", "music" -> Music
            "ring", "ringer" -> Ring
            "notif", "notification", "notifications" -> Notification
            "alarm" -> Alarm
            "call", "voice", "voice_call" -> Call
            else -> null
        }
    }
}

/** Structured request backing `phone_settings`. */
data class DeviceSettingsRequest(
    val action: DeviceSettingsAction,
    val stream: AudioStreamKind? = null,
    val percent: Int? = null,
    val auto: Boolean? = null,
    val enabled: Boolean? = null,
)

/** Live typed Android device-state snapshot returned by `phone_settings` (`action=get`). */
data class DeviceStateSnapshot(
    val batteryPercent: Int,
    val charging: Boolean,
    val pluggedType: String,
    val batteryTempC: Float? = null,
    val powerSaveMode: Boolean = false,
    val screenInteractive: Boolean = true,
    val brightnessPercent: Int? = null,
    val autoBrightness: Boolean? = null,
    val autoRotate: Boolean? = null,
    val rotationDegrees: Int = 0,
    val ringerMode: String = "unknown",
    val volumesPercent: Map<String, Int> = emptyMap(),
    val airplaneMode: Boolean? = null,
    val wifiEnabled: Boolean? = null,
    val canWriteSettings: Boolean = false,
    val displayWidthPx: Int = 0,
    val displayHeightPx: Int = 0,
    val displayRefreshHz: Float? = null,
) {
    fun format(): String = buildString {
        appendLine("battery: $batteryPercent% (${if (charging) "charging · $pluggedType" else "not charging"})")
        batteryTempC?.let { appendLine("battery_temp_c: ${"%.1f".format(it)}") }
        appendLine("power_save_mode: $powerSaveMode")
        appendLine("screen_on: $screenInteractive")
        if (displayWidthPx > 0 && displayHeightPx > 0) {
            val hz = displayRefreshHz?.let { " @ ${"%.0f".format(it)}Hz" }.orEmpty()
            appendLine("display: ${displayWidthPx}x$displayHeightPx$hz (rotation ${rotationDegrees}°)")
        } else {
            appendLine("rotation_degrees: $rotationDegrees")
        }
        brightnessPercent?.let { appendLine("brightness_percent: $it%") }
        autoBrightness?.let { appendLine("auto_brightness: $it") }
        autoRotate?.let { appendLine("auto_rotate: $it") }
        appendLine("ringer_mode: $ringerMode")
        if (volumesPercent.isNotEmpty()) {
            appendLine("volumes: " + volumesPercent.entries.joinToString(", ") { "${it.key}=${it.value}%" })
        }
        airplaneMode?.let { appendLine("airplane_mode: $it") }
        wifiEnabled?.let { appendLine("wifi_enabled: $it") }
        append("can_write_settings: $canWriteSettings")
    }
}

/** Result returned by `PhoneDeviceSettings.execute`. */
data class DeviceSettingsResult(
    val summary: String,
    val snapshot: DeviceStateSnapshot? = null,
    val verified: Boolean = true,
    val note: String? = null,
) {
    fun format(): String = buildString {
        append(summary)
        if (snapshot != null) appendLine().append(snapshot.format())
        if (!note.isNullOrBlank()) append("\nnote: ").append(note)
    }
}

/** Pure JVM validation & conversion rules for `phone_settings`. */
object PhoneSettingsRules {
    fun validate(request: DeviceSettingsRequest): PhoneStepOutcome.Error? = when (request.action) {
        DeviceSettingsAction.SetVolume -> when {
            request.stream == null -> PhoneStepOutcome.Error(PhoneErrorCode.UNSUPPORTED_TYPE, "Specify stream: music, ring, notification, alarm, or call", ControlLayer.Internal)
            request.percent == null || request.percent !in 0..100 -> PhoneStepOutcome.Error(PhoneErrorCode.UNSUPPORTED_TYPE, "percent must be between 0 and 100", ControlLayer.Internal)
            else -> null
        }
        DeviceSettingsAction.SetBrightness -> when {
            request.auto == null && (request.percent == null || request.percent !in 0..100) ->
                PhoneStepOutcome.Error(PhoneErrorCode.UNSUPPORTED_TYPE, "Specify percent (0..100) and/or auto (true/false)", ControlLayer.Internal)
            request.percent != null && request.percent !in 0..100 ->
                PhoneStepOutcome.Error(PhoneErrorCode.UNSUPPORTED_TYPE, "percent must be between 0 and 100", ControlLayer.Internal)
            else -> null
        }
        DeviceSettingsAction.SetAutoRotate ->
            if (request.enabled == null) PhoneStepOutcome.Error(PhoneErrorCode.UNSUPPORTED_TYPE, "Specify enabled (true/false)", ControlLayer.Internal) else null
        DeviceSettingsAction.Get, DeviceSettingsAction.OpenWriteSettings -> null
    }

    fun percentToRawBrightness(percent: Int): Int = ((percent.coerceIn(0, 100) / 100f) * 255f).toInt().coerceIn(1, 255)
    fun rawBrightnessToPercent(raw: Int): Int = ((raw.coerceIn(0, 255) / 255f) * 100f).toInt().coerceIn(0, 100)
    fun percentToVolumeIndex(percent: Int, maxIndex: Int): Int = if (maxIndex <= 0) 0 else ((percent.coerceIn(0, 100) / 100f) * maxIndex).toInt().coerceIn(0, maxIndex)
    fun volumeIndexToPercent(index: Int, maxIndex: Int): Int = if (maxIndex <= 0) 0 else ((index.toFloat() / maxIndex) * 100f).toInt().coerceIn(0, 100)
}
