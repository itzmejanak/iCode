package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.domain.phone.ClipboardAction
import dev.icode.mobile.domain.phone.ClipboardRequest
import dev.icode.mobile.domain.phone.NotificationActionKind
import dev.icode.mobile.domain.phone.NotificationRequest
import dev.icode.mobile.domain.phone.PhoneClipboardRules
import dev.icode.mobile.domain.phone.PhoneNotificationRules
import dev.icode.mobile.domain.phone.PhoneScreen
import org.json.JSONObject

/**
 * What a phone act's step and approval say (docs/voice-and-phone-control.md) — "Tap [12] “Send”" —
 * and the app it acts in, read from the screen it was asked on.
 */
internal object PhoneSummaries {
    /** The words of [tool]'s act with [arguments], on [screen]. Never throws. */
    fun of(tool: String, arguments: JSONObject, screen: PhoneScreen?): String = runCatching {
        val element = arguments.optInt("element", 0).takeIf { it > 0 }
        val named = named(arguments, screen)
        when (tool) {
            "phone_see" -> "Read the screen"
            "phone_act" -> steps(arguments).let { steps -> steps.singleOrNull()?.let { of(PhoneActSteps.oldName(it), it, screen) } ?: "Run ${steps.size} phone ${if (steps.size == 1) "action" else "actions"}" }
            "phone_choose" -> "Choose “${arguments.optString("option").take(LABEL)}” in ${named ?: "a list"}"
            "phone_copy" -> "Copy the text of ${named ?: "an element"}"
            "phone_paste" -> "Paste “${arguments.optString("name").take(LABEL)}” into ${named ?: "a field"}"
            "phone_apps" -> "Apps: ${arguments.optString("action").ifBlank { "list" }} ${arguments.optString("package_name").ifBlank { arguments.optString("query") }}".trim()
            "phone_open_app" -> "Open ${arguments.optString("name")}"
            "phone_clipboard" -> PhoneClipboardRules.redactedSummary(
                action = ClipboardAction.fromId(arguments.optString("action")) ?: ClipboardAction.Get,
                mimeType = arguments.optString("mime_type").ifBlank { ClipboardRequest.DEFAULT_MIME },
                charCount = arguments.optString("text").length,
                sensitive = arguments.optBoolean("sensitive", false),
            )
            "phone_notifications" -> PhoneNotificationRules.redactedSummary(
                NotificationRequest(
                    action = NotificationActionKind.fromId(arguments.optString("action")) ?: NotificationActionKind.Status,
                    replyText = arguments.optString("reply_text").takeIf { arguments.has("reply_text") && !arguments.isNull("reply_text") },
                    includeText = !arguments.has("include_text") || arguments.optBoolean("include_text", true),
                ),
            )
            "phone_settings" -> "Device settings (${arguments.optString("action").ifBlank { "get" }})"
            "phone_media" -> "Media & files (${arguments.optString("action").ifBlank { "status" }})"
            "phone_package_ops" -> "Package ${arguments.optString("action").ifBlank { "inspect" }} ${arguments.optString("package_name")}".trim()
            "phone_launch" -> when {
                arguments.optBoolean("probe_duplicates", false) -> "Probe duplicates for “${arguments.optString("label").ifBlank { arguments.optString("package_name") }}”"
                arguments.optBoolean("resolve_only", false) -> "Resolve ${arguments.optString("action").ifBlank { arguments.optString("package_name").ifBlank { arguments.optString("component") } }}"
                arguments.optString("component").isNotBlank() -> "Launch ${arguments.optString("component")}"
                arguments.optString("package_name").isNotBlank() -> "Open ${arguments.optString("package_name")}"
                arguments.optString("label").isNotBlank() -> "Open ${arguments.optString("label")}"
                arguments.optString("file_path").isNotBlank() -> "Share ${arguments.optString("file_path").substringAfterLast('/')}"
                arguments.optString("data_uri").isNotBlank() -> "Open ${sanitizeUri(arguments.optString("data_uri"))}"
                else -> "Launch ${arguments.optString("action").ifBlank { arguments.optString("settings") }}"
            }
            "phone_open" -> opening(arguments)
            "phone_tap" -> (
                when {
                    arguments.optBoolean("double_tap") -> "Double-tap "
                    arguments.optBoolean("hold") -> "Hold "
                    else -> "Tap "
                }
                ) + (named ?: "the picture at (${arguments.optInt("x")}, ${arguments.optInt("y")})")
            "phone_type" -> {
                val target = element?.let { number -> screen?.element(number) }
                val isPassword = target?.states?.contains("password") == true
                val typed = if (isPassword) "(${arguments.optString("text").length} chars)" else "“${arguments.optString("text").take(TEXT)}”"
                "Type $typed into ${named ?: "the focused field"}" + if (arguments.optBoolean("submit")) " and submit" else ""
            }
            "phone_fill" -> {
                val n = arguments.optJSONArray("fields")?.length() ?: 0
                "Fill $n ${if (n == 1) "field" else "fields"}" + if (arguments.has("tap_after")) " and submit" else ""
            }
            "phone_actions" -> {
                val n = arguments.optJSONArray("steps")?.length() ?: 0
                "Run $n phone ${if (n == 1) "action" else "actions"}"
            }
            "phone_scroll" -> {
                val dist = arguments.optString("distance").trim().takeIf { it.isNotEmpty() && !it.equals("medium", true) }?.let { " ($it)" }.orEmpty()
                val cnt = arguments.optInt("count", 1).coerceIn(1, 5).let { if (it > 1) " ×$it" else "" }
                val to = arguments.optString("until").takeIf { it.isNotBlank() && !arguments.isNull("until") }?.let { "to “${it.take(LABEL)}”" }
                "Scroll ${named ?: "the screen"} ${to ?: "${arguments.optString("direction")}$dist$cnt"}"
            }
            "phone_drag" -> if (element != null && arguments.optString("direction").isNotBlank()) {
                "Swipe ${named ?: "element"} ${arguments.optString("direction")}"
            } else if (arguments.has("percent")) {
                "Set ${named ?: "slider"} to ${arguments.optInt("percent")}%"
            } else {
                "Drag (${arguments.optInt("x1", arguments.optInt("x"))}, ${arguments.optInt("y1", arguments.optInt("y"))}) to (${arguments.optInt("x2")}, ${arguments.optInt("y2")})"
            }
            "phone_pinch" -> (if (arguments.optDouble("scale", 1.0) >= 1.0) "Zoom in" else "Zoom out") +
                " at (${arguments.optInt("x")}, ${arguments.optInt("y")})"
            "phone_wait" -> arguments.optString("until").takeIf { it.isNotBlank() }?.let { "Wait for “${it.take(LABEL)}”" } ?: "Wait ${arguments.optInt("seconds", 2)}s"
            "phone_key" -> "Press ${arguments.optString("key")}"
            else -> tool
        }
    }.getOrDefault(tool)

    /** "[12] “Send”", or the words it is to be found by; null when the act names no control. */
    private fun named(arguments: JSONObject, screen: PhoneScreen?): String? =
        arguments.optInt("element", 0).takeIf { it > 0 }?.let { number -> "[$number]" + (screen?.element(number)?.label?.takeIf { it.isNotEmpty() }?.let { " “${it.take(LABEL)}”" } ?: "") }
            ?: arguments.optString("find").takeIf { it.isNotBlank() }?.let { "“${it.take(LABEL)}”" }

    private fun steps(arguments: JSONObject): List<JSONObject> = arguments.optJSONArray("steps").let { steps -> (0 until (steps?.length() ?: 0)).mapNotNull { steps?.optJSONObject(it) } }

    private fun opening(arguments: JSONObject): String {
        fun given(name: String) = arguments.optString(name).takeIf { it.isNotBlank() && !arguments.isNull(name) }
        val app = given("app")
        val what = given("link")?.let(::sanitizeUri) ?: given("settings")?.let { if (app != null) "App info of $app" else "Settings › $it" }
            ?: given("file")?.substringAfterLast('/')?.let { if (given("action")?.contains("view", ignoreCase = true) == true) it else "the share of $it" } ?: app ?: given("action").orEmpty()
        return when (given("check")?.trim()?.lowercase()) {
            "handlers" -> "Check which apps can open $what"
            "duplicates" -> "Probe duplicates for “$what”"
            else -> "Open $what"
        }
    }

    /**
     * The app [tool]'s act with [arguments] is in, on [screen]: its name where it is known here, and its
     * package; null for an app named by the act (phone_open_app), which the launcher finds.
     */
    fun app(tool: String, arguments: JSONObject, screen: PhoneScreen?): Pair<String?, String>? {
        val element = arguments.optInt("element", 0).takeIf { it > 0 }?.let { number -> screen?.element(number) }
        return when (tool) {
            "phone_open_app" -> null
            "phone_open" -> if (arguments.optString("link").isNotBlank()) LINKS else null to SETTINGS
            "phone_key" -> {
                val word = arguments.optString("key").trim().replace('_', ' ')
                if (word.equals("home", true) || word.equals("recents", true) || word.equals("notifications", true) || word.equals("quick settings", true)) {
                    null to SYSTEM_UI
                } else {
                    screen?.app?.takeIf { it.isNotEmpty() }?.let { null to it }
                }
            }
            else -> (element?.app ?: screen?.app)?.takeIf { it.isNotEmpty() }?.let { null to it }
        }
    }

    /** Strictly redacted summary safe for [dev.icode.mobile.data.phone.PhoneAuditLog] and live narration. */
    fun auditSummary(tool: String, arguments: JSONObject, screen: PhoneScreen?): String = when (tool) {
        "phone_act" -> steps(arguments).singleOrNull()?.let { auditSummary(PhoneActSteps.oldName(it), it, screen) } ?: of(tool, arguments, screen)
        "phone_type" -> {
            "Type (${arguments.optString("text").length} chars) into ${named(arguments, screen) ?: "the focused field"}" + if (arguments.optBoolean("submit")) " and submit" else ""
        }
        else -> of(tool, arguments, screen)
    }

    /** Strips userinfo, query parameters, and fragments from URIs so tokens never leak into summaries or audits. */
    fun sanitizeUri(raw: String): String {
        val trimmed = raw.trim()
        val scheme = trimmed.substringBefore(':', "").lowercase()
        if (scheme in REDACTED_SCHEMES) return "$scheme:(redacted)"
        val noFragment = trimmed.substringBefore('#')
        val noQuery = noFragment.substringBefore('?')
        val authoritySplit = noQuery.indexOf("://")
        if (authoritySplit < 0) return noQuery.take(LABEL * 2)
        val afterScheme = authoritySplit + 3
        val pathStart = noQuery.indexOf('/', afterScheme).let { if (it < 0) noQuery.length else it }
        val authority = noQuery.substring(afterScheme, pathStart)
        val cleanHost = authority.substringAfterLast('@')
        return noQuery.substring(0, afterScheme) + cleanHost + noQuery.substring(pathStart)
    }

    /** A link opens in whatever app takes it: allowed once for every link of the chat. */
    private val LINKS = "Links" to "links"
    private val REDACTED_SCHEMES = setOf("tel", "mailto", "sms", "smsto")
    private const val SETTINGS = "com.android.settings"
    private const val SYSTEM_UI = "com.android.systemui"
    private const val LABEL = 40
    private const val TEXT = 40
}
