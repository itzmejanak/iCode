package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.phone.ClipboardAction
import dev.icode.mobile.domain.phone.ClipboardRequest
import dev.icode.mobile.domain.phone.PhoneClipboardRules
import org.json.JSONObject

/**
 * Typed clipboard tool (#86) shared identically by native Assistant and all coding agents.
 * Always redacts clipboard content from summaries, live narration, and audit entries.
 */
internal class PhoneClipboardTool(
    private val phone: PhoneControl,
    private val internal: PhoneInternalTools,
) : AssistantTool {
    override val name = AssistantToolName.PhoneClipboard.id
    override val description =
        "Typed Android clipboard tool supporting get, set, clear, and undo (restore prior clip). " +
            "Reads require Confirm by default, and work in another app too while phone control is on. Undo is there only when undo_available is true. " +
            "Sensitive writes set EXTRA_IS_SENSITIVE (visual hint only). Content is always redacted from logs, narration, and audits."
    override val parameters = listOf(
        AssistantParameter(
            name = "action",
            description = "Clipboard action: get, set, clear, or undo",
            type = AssistantParameterType.Choice(listOf("get", "set", "clear", "undo")),
            required = true,
        ),
        AssistantParameter("text", "Text payload (required for action=set)", AssistantParameterType.Text, required = false),
        AssistantParameter("mime_type", "MIME type: text/plain (default) or text/html", AssistantParameterType.Text, required = false),
        AssistantParameter("label", "Optional clip label (default iCode)", AssistantParameterType.Text, required = false),
        AssistantParameter("sensitive", "Mark clip with EXTRA_IS_SENSITIVE visual privacy hint (default false)", AssistantParameterType.Boolean, required = false),
    )
    override val kind = AssistantToolKind.Change
    override val buildsOn = ON_THE_PHONE

    override fun summary(arguments: JSONObject): String {
        val action = ClipboardAction.fromId(arguments.optString("action")) ?: ClipboardAction.Get
        val mime = arguments.textOrNull("mime_type") ?: ClipboardRequest.DEFAULT_MIME
        val count = arguments.optString("text").length
        val sensitive = arguments.optBoolean("sensitive", false)
        return PhoneClipboardRules.redactedSummary(action, mime, count, sensitive)
    }

    override suspend fun run(arguments: JSONObject): String {
        val rawAction = arguments.optString("action")
        val action = ClipboardAction.fromId(rawAction)
            ?: throw AssistantToolException("action must be get, set, clear, or undo")
        val request = ClipboardRequest(
            action = action,
            text = if (arguments.has("text") && !arguments.isNull("text")) arguments.optString("text") else null,
            mimeType = arguments.textOrNull("mime_type") ?: ClipboardRequest.DEFAULT_MIME,
            label = arguments.textOrNull("label") ?: ClipboardRequest.DEFAULT_LABEL,
            sensitive = arguments.optBoolean("sensitive", false),
        )
        return internal.narrateAndAudit(name, arguments, summary(arguments)) {
            phone.clipboard(request).format()
        }
    }
}
