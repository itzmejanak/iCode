package dev.icode.mobile.domain.phone

/** Supported actions for `phone_notifications` (active notifications only — never historical). */
enum class NotificationActionKind(val id: String) {
    Status("status"),
    OpenAccessSettings("open_access_settings"),
    List("list"),
    Dismiss("dismiss"),
    Action("action"),
    ;

    val isWrite: Boolean get() = this == Dismiss || this == Action

    companion object {
        fun fromId(raw: String): NotificationActionKind? = entries.firstOrNull { it.id == raw.trim().lowercase() }
    }
}

/** Structured request backing `phone_notifications`. */
data class NotificationRequest(
    val action: NotificationActionKind,
    val packageName: String? = null,
    val query: String? = null,
    val key: String? = null,
    val actionIndex: Int? = null,
    val replyText: String? = null,
    val includeText: Boolean = true,
    val limit: Int = DEFAULT_LIMIT,
) {
    companion object {
        const val DEFAULT_LIMIT = 25
        const val MAX_LIMIT = 50
    }
}

/** Action button exposed on an active Android notification. */
data class NotificationActionInfo(
    val index: Int,
    val title: String,
    val supportsReply: Boolean = false,
)

/** One accessible active notification returned by `PhoneNotificationListener`. */
data class ActiveNotificationEntry(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val postTimeMs: Long,
    val title: String? = null,
    val text: String? = null,
    val ongoing: Boolean = false,
    val clearable: Boolean = true,
    val actions: List<NotificationActionInfo> = emptyList(),
)

/** Typed result returned by `PhoneNotifications.execute`. */
data class NotificationResult(
    val accessGranted: Boolean,
    val listenerConnected: Boolean,
    val summary: String,
    val entries: List<ActiveNotificationEntry> = emptyList(),
    val includeText: Boolean = true,
    val note: String? = null,
) {
    fun format(): String = buildString {
        appendLine(summary)
        appendLine("scope: active_only (historical notifications are not exposed by Android)")
        appendLine("access_granted: $accessGranted")
        append("listener_connected: $listenerConnected")
        if (entries.isNotEmpty()) {
            appendLine()
            append("notifications (${entries.size}):")
            entries.forEach { n ->
                appendLine()
                append("- ").append(n.appLabel).append(" (").append(n.packageName).append(") · key=").append(n.key)
                if (n.ongoing) append(" · ongoing")
                if (!n.clearable) append(" · non-clearable")
                if (includeText) {
                    if (!n.title.isNullOrBlank()) append(" · title=\"").append(n.title).append('"')
                    if (!n.text.isNullOrBlank()) append(" · text=\"").append(n.text).append('"')
                } else {
                    append(" · content redacted (metadata only)")
                }
                if (n.actions.isNotEmpty()) {
                    append(" · actions=[")
                    append(n.actions.joinToString(", ") { "${it.index}:${it.title}${if (it.supportsReply) "(reply)" else ""}" })
                    append(']')
                }
            }
        }
        if (!note.isNullOrBlank()) append("\nnote: ").append(note)
    }
}

/** Pure JVM filtering and privacy redaction helpers for `phone_notifications`. */
object PhoneNotificationRules {
    fun filter(entries: List<ActiveNotificationEntry>, request: NotificationRequest): List<ActiveNotificationEntry> {
        val pkg = request.packageName?.trim()?.takeIf { it.isNotEmpty() }
        val search = request.query?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        return entries
            .asSequence()
            .filter { pkg == null || it.packageName == pkg }
            .filter { n ->
                search == null ||
                    n.appLabel.lowercase().contains(search) ||
                    n.packageName.lowercase().contains(search) ||
                    n.title.orEmpty().lowercase().contains(search) ||
                    (request.includeText && n.text.orEmpty().lowercase().contains(search))
            }
            .sortedByDescending { it.postTimeMs }
            .take(request.limit.coerceIn(1, NotificationRequest.MAX_LIMIT))
            .toList()
    }

    /** Safe audit summary that never leaks notification message bodies or reply text. */
    fun redactedSummary(request: NotificationRequest): String = when (request.action) {
        NotificationActionKind.Status -> "Check notification access"
        NotificationActionKind.OpenAccessSettings -> "Open Notification access settings"
        NotificationActionKind.List -> if (request.includeText) "List active notifications" else "List active notifications (metadata only)"
        NotificationActionKind.Dismiss -> "Dismiss notification"
        NotificationActionKind.Action -> if (request.replyText != null) "Reply to notification (text redacted)" else "Trigger notification action"
    }
}
