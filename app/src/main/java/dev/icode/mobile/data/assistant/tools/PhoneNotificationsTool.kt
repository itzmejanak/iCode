package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.NotificationActionKind
import dev.icode.mobile.domain.phone.NotificationRequest
import dev.icode.mobile.domain.phone.PhoneNotificationRules
import org.json.JSONObject

/** Authorized active-notification tool (`phone_notifications`). Never claims historical access. */
internal class PhoneNotificationsTool(
    private val phone: PhoneControl,
    private val internal: PhoneInternalTools,
) : AssistantTool {
    override val name = AssistantToolName.PhoneNotifications.id
    override val description =
        "Reads and acts on accessible ACTIVE Android notifications (no historical access). " +
            "Requires the user to enable Notification access in Android Settings (call open_access_settings if denied). " +
            "Supports status, open_access_settings, list, dismiss, and action (including RemoteInput replies). Never logs message bodies."
    override val parameters = listOf(
        AssistantParameter("action", "Action: status, open_access_settings, list, dismiss, or action", AssistantParameterType.Choice(listOf("status", "open_access_settings", "list", "dismiss", "action")), required = true),
        AssistantParameter("package_name", "Optional package filter for list", AssistantParameterType.Text, required = false),
        AssistantParameter("query", "Optional text filter for list", AssistantParameterType.Text, required = false),
        AssistantParameter("key", "Notification key from list (for dismiss/action)", AssistantParameterType.Text, required = false),
        AssistantParameter("action_index", "Action button index from list (for action)", AssistantParameterType.Integer, required = false),
        AssistantParameter("reply_text", "Optional reply text for RemoteInput actions", AssistantParameterType.Text, required = false),
        AssistantParameter("include_text", "Include title/body text (default true; false returns metadata only)", AssistantParameterType.Boolean, required = false),
        AssistantParameter("limit", "Maximum rows (1..50, default 25)", AssistantParameterType.Integer, required = false),
    )
    override val kind = AssistantToolKind.Change
    override val buildsOn = ON_THE_PHONE

    private fun parse(arguments: JSONObject): NotificationRequest {
        val action = NotificationActionKind.fromId(arguments.optString("action")) ?: NotificationActionKind.Status
        return NotificationRequest(
            action = action,
            packageName = arguments.textOrNull("package_name"),
            query = arguments.textOrNull("query"),
            key = arguments.textOrNull("key"),
            actionIndex = if (arguments.has("action_index") && !arguments.isNull("action_index")) arguments.optInt("action_index") else null,
            replyText = if (arguments.has("reply_text") && !arguments.isNull("reply_text")) arguments.optString("reply_text") else null,
            includeText = !arguments.has("include_text") || arguments.optBoolean("include_text", true),
            limit = if (arguments.has("limit")) arguments.optInt("limit", NotificationRequest.DEFAULT_LIMIT) else NotificationRequest.DEFAULT_LIMIT,
        )
    }

    override fun summary(arguments: JSONObject): String = PhoneNotificationRules.redactedSummary(parse(arguments))

    override suspend fun run(arguments: JSONObject): String {
        val raw = arguments.optString("action")
        if (NotificationActionKind.fromId(raw) == null) {
            throw AssistantToolException("action must be status, open_access_settings, list, dismiss, or action")
        }
        val req = parse(arguments)
        val services = phone.devices ?: throw AssistantToolException(phoneOffError(ControlLayer.Internal).format())
        return internal.narrateAndAudit(name, arguments, PhoneNotificationRules.redactedSummary(req)) {
            services.notifications(req).format()
        }
    }
}
