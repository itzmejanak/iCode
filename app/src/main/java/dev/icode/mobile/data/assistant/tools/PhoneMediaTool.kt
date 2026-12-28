package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.MediaActionKind
import dev.icode.mobile.domain.phone.MediaKind
import dev.icode.mobile.domain.phone.MediaRequest
import dev.icode.mobile.domain.phone.MediaSort
import org.json.JSONObject

/** Scoped MediaStore + SAF document query tool (`phone_media`). No unrestricted storage required. */
internal class PhoneMediaTool(
    private val phone: PhoneControl,
    private val internal: PhoneInternalTools,
) : AssistantTool {
    override val name = AssistantToolName.PhoneMedia.id
    override val description =
        "Queries permitted Android MediaStore media (images, videos, audio) and Storage Access Framework documents, " +
            "inspects content:// metadata, requests scoped media permissions, or opens Android's SAF document picker."
    override val parameters = listOf(
        AssistantParameter("action", "Action: status, query_media, query_documents, metadata, pick_document, or request_media_permission", AssistantParameterType.Choice(listOf("status", "query_media", "query_documents", "metadata", "pick_document", "request_media_permission")), required = true),
        AssistantParameter("kind", "Media kind: image, video, audio, or all (default all)", AssistantParameterType.Text, required = false),
        AssistantParameter("query", "Optional filename or path filter", AssistantParameterType.Text, required = false),
        AssistantParameter("mime_type", "Optional MIME filter (e.g. application/pdf, image/*)", AssistantParameterType.Text, required = false),
        AssistantParameter("uri", "content:// URI for metadata inspection", AssistantParameterType.Text, required = false),
        AssistantParameter("sort", "Sort order: recent (default), name, or size", AssistantParameterType.Text, required = false),
        AssistantParameter("limit", "Maximum rows (1..100, default 30)", AssistantParameterType.Integer, required = false),
    )
    override val kind = AssistantToolKind.Read

    override fun summary(arguments: JSONObject): String = when (MediaActionKind.fromId(arguments.optString("action"))) {
        MediaActionKind.Status -> "Check media permissions"
        MediaActionKind.QueryMedia -> "Query ${arguments.optString("kind").ifBlank { "media" }} library"
        MediaActionKind.QueryDocuments -> "Query permitted documents"
        MediaActionKind.Metadata -> "Inspect content URI metadata"
        MediaActionKind.PickDocument -> "Pick document via SAF"
        MediaActionKind.RequestMediaPermission -> "Request media permission"
        null -> "Media & files"
    }

    override suspend fun run(arguments: JSONObject): String {
        val action = MediaActionKind.fromId(arguments.optString("action"))
            ?: throw AssistantToolException("action must be status, query_media, query_documents, metadata, pick_document, or request_media_permission")
        val services = phone.devices ?: throw AssistantToolException(phoneOffError(ControlLayer.Internal).format())
        val req = MediaRequest(
            action = action,
            kind = MediaKind.fromId(arguments.textOrNull("kind")),
            query = arguments.textOrNull("query"),
            mimeType = arguments.textOrNull("mime_type"),
            uri = arguments.textOrNull("uri"),
            sort = MediaSort.fromId(arguments.textOrNull("sort")),
            limit = if (arguments.has("limit")) arguments.optInt("limit", MediaRequest.DEFAULT_LIMIT) else MediaRequest.DEFAULT_LIMIT,
        )
        return internal.narrateAndAudit(name, arguments, summary(arguments)) { services.media(req).format() }
    }
}
