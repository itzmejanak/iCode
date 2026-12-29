package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.phone.AudioStreamKind
import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.DeviceSettingsAction
import dev.icode.mobile.domain.phone.DeviceSettingsRequest
import org.json.JSONObject

/** Authoritative device-state and controlled system-settings tool (`phone_settings`). */
internal class PhoneSettingsTool(
    private val phone: PhoneControl,
    private val internal: PhoneInternalTools,
) : AssistantTool {
    override val name = AssistantToolName.PhoneSettings.id
    override val description =
        "Reads live Android device state (battery, charging, temp, power save, display size/Hz/rotation, brightness, " +
            "auto-rotate, ringer/volumes, airplane/Wi-Fi, WRITE_SETTINGS grant) and performs verified writes for volume, " +
            "brightness, and auto-rotate. Brightness/rotation writes require WRITE_SETTINGS (call open_write_settings if denied)."
    override val parameters = listOf(
        AssistantParameter("action", "Action: get, set_volume, set_brightness, set_auto_rotate, or open_write_settings", AssistantParameterType.Choice(listOf("get", "set_volume", "set_brightness", "set_auto_rotate", "open_write_settings")), required = true),
        AssistantParameter("stream", "Audio stream for set_volume: music, ring, notification, alarm, or call", AssistantParameterType.Text, required = false),
        AssistantParameter("percent", "Target percentage 0..100 for set_volume or set_brightness", AssistantParameterType.Integer, required = false),
        AssistantParameter("auto", "Enable/disable auto-brightness (for set_brightness)", AssistantParameterType.Boolean, required = false),
        AssistantParameter("enabled", "Enable/disable auto-rotate (for set_auto_rotate)", AssistantParameterType.Boolean, required = false),
    )
    override val kind = AssistantToolKind.Change
    override val buildsOn = ON_THE_PHONE

    override fun summary(arguments: JSONObject): String = when (DeviceSettingsAction.fromId(arguments.optString("action"))) {
        DeviceSettingsAction.Get -> "Read device state"
        DeviceSettingsAction.SetVolume -> "Set ${arguments.optString("stream").ifBlank { "audio" }} volume to ${arguments.optInt("percent")}%"
        DeviceSettingsAction.SetBrightness -> "Update display brightness"
        DeviceSettingsAction.SetAutoRotate -> "Set auto-rotate ${if (arguments.optBoolean("enabled")) "on" else "off"}"
        DeviceSettingsAction.OpenWriteSettings -> "Open Modify system settings"
        null -> "Device settings"
    }

    override suspend fun run(arguments: JSONObject): String {
        val action = DeviceSettingsAction.fromId(arguments.optString("action"))
            ?: throw AssistantToolException("action must be get, set_volume, set_brightness, set_auto_rotate, or open_write_settings")
        val services = phone.devices ?: throw AssistantToolException(phoneOffError(ControlLayer.Internal).format())
        val req = DeviceSettingsRequest(
            action = action,
            stream = arguments.textOrNull("stream")?.let(AudioStreamKind::fromId),
            percent = if (arguments.has("percent") && !arguments.isNull("percent")) arguments.optInt("percent") else null,
            auto = if (arguments.has("auto") && !arguments.isNull("auto")) arguments.optBoolean("auto") else null,
            enabled = if (arguments.has("enabled") && !arguments.isNull("enabled")) arguments.optBoolean("enabled") else null,
        )
        return internal.narrateAndAudit(name, arguments, summary(arguments)) { services.settings(req).format() }
    }
}
