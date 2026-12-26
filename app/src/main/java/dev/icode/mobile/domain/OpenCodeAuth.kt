package dev.icode.mobile.domain

import java.util.Locale

/** Secret-free summary of a saved OpenCode account credential. */
data class OpenCodeCredential(
    val id: String,
    val integrationId: String,
    val label: String = "",
    val active: Boolean = false,
    val type: String = "",
)

/** Selectable option for a dynamic OpenCode integration auth form field. */
data class OpenCodeAuthOption(
    val value: String,
    val label: String,
    val description: String = "",
)

/** One backend-described input field shown before launching an OpenCode auth method. */
data class OpenCodeAuthField(
    val key: String,
    val title: String,
    val description: String = "",
    val required: Boolean = false,
    val options: List<OpenCodeAuthOption> = emptyList(),
    val defaultValue: String = "",
    val secret: Boolean = false,
    val hidden: Boolean = false,
)

/** One authentication method exposed by OpenCode v2 `/api/integration`. */
data class OpenCodeAuthMethod(
    val id: String,
    val type: String,
    val label: String,
    val form: List<OpenCodeAuthField> = emptyList(),
)

/** One built-in OpenCode integration (OpenCode Go/Console, ChatGPT, Claude, Copilot, API keys, ...). */
data class OpenCodeIntegration(
    val id: String,
    val name: String,
    val methods: List<OpenCodeAuthMethod> = emptyList(),
    val connectedCount: Int = 0,
    val needsAuthMessage: String? = null,
) {
    val interactiveMethods: List<OpenCodeAuthMethod>
        get() = methods
            .filter { it.type in INTERACTIVE_TYPES }
            .sortedBy { typePriority(it.type) }

    companion object {
        private val INTERACTIVE_TYPES = setOf("oauth", "key", "external")

        private fun typePriority(type: String): Int = when (type) {
            "oauth" -> 0
            "key" -> 1
            else -> 2
        }
    }
}

/** Pure ranking, filtering, summary, and device-code rules for OpenCode native auth. */
object OpenCodeAuthRules {
    private val POPULAR_ORDER = listOf(
        "openai",
        "anthropic",
        "github-copilot",
        "google",
        "openrouter",
        "deepseek",
    )
    private val DEVICE_CODE_RE = Regex("""\b([A-Z0-9]{4}-[A-Z0-9]{4,5})\b""")
    private val WHITESPACE_RE = Regex("""\s+""")

    /** Filters to interactive or connected integrations and pins OpenCode & popular OAuth providers first. */
    fun rankAndFilter(integrations: List<OpenCodeIntegration>, query: String): List<OpenCodeIntegration> {
        val tokens = query.trim().lowercase(Locale.ROOT).split(WHITESPACE_RE).filter { it.isNotEmpty() }
        return integrations
            .filter { item -> item.interactiveMethods.isNotEmpty() || item.connectedCount > 0 }
            .filter { item ->
                if (tokens.isEmpty()) return@filter true
                val hay = buildString {
                    append(item.name).append(' ').append(item.id)
                    item.methods.forEach { append(' ').append(it.label).append(' ').append(it.type) }
                }.lowercase(Locale.ROOT)
                tokens.all { it in hay }
            }
            .sortedWith(
                compareBy<OpenCodeIntegration>(
                    { rankOf(it) },
                    { it.name.lowercase(Locale.ROOT) },
                ),
            )
    }

    /** Formats connected credentials into a concise Hub subtitle/label; null when none are connected. */
    fun accountSummary(
        credentials: List<OpenCodeCredential>,
        integrations: List<OpenCodeIntegration> = emptyList(),
    ): String? {
        if (credentials.isEmpty()) return null
        val names = integrations.associate { it.id to it.name }
        val primary = credentials.firstOrNull { it.active } ?: credentials.first()
        val baseName = names[primary.integrationId]?.takeIf { it.isNotBlank() }
            ?: defaultDisplayName(primary.integrationId)
        val cleanLabel = primary.label.trim()
        val head = if (cleanLabel.isNotEmpty() && !cleanLabel.equals(baseName, ignoreCase = true)) {
            "$baseName · $cleanLabel"
        } else {
            baseName
        }
        return if (credentials.size > 1) "$head + ${credentials.size - 1} more" else head
    }

    /** Extracts a one-time device verification code (e.g. `ABCD-1234`) from OpenCode instructions. */
    fun extractDeviceCode(instructions: String?): String? =
        instructions?.let { DEVICE_CODE_RE.find(it)?.groupValues?.getOrNull(1) }

    /** Drops boilerplate captions that only repeat [userCode] already shown in `DeviceCodeCard`. */
    fun extraInstruction(instructions: String?, userCode: String?): String? {
        val trimmed = instructions?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val code = userCode?.trim().orEmpty()
        if (code.isNotEmpty() && trimmed.contains(code, ignoreCase = true)) {
            val rest = trimmed.replace(code, "", ignoreCase = true)
                .lowercase(Locale.ROOT)
                .replace(Regex("[^a-z]+"), "")
            val isBoilerplate = rest.isEmpty() ||
                rest in setOf("entercode", "code", "usecode", "enter", "paste") ||
                (rest.length <= 16 && "code" in rest)
            if (isBoilerplate) return null
        }
        return trimmed
    }

    private fun rankOf(item: OpenCodeIntegration): Int {
        if (item.id == "opencode") return 0
        if (item.connectedCount > 0) return 1
        val popularIdx = POPULAR_ORDER.indexOf(item.id)
        if (popularIdx >= 0) return 10 + popularIdx
        return if (item.interactiveMethods.any { it.type == "oauth" }) 30 else 40
    }

    private fun defaultDisplayName(integrationId: String): String = when (integrationId.lowercase(Locale.ROOT)) {
        "opencode" -> "OpenCode"
        "openai" -> "OpenAI"
        "anthropic" -> "Anthropic"
        "github-copilot" -> "GitHub Copilot"
        "openrouter" -> "OpenRouter"
        "deepseek" -> "DeepSeek"
        else -> integrationId.replace('-', ' ').replace('_', ' ')
            .split(' ').filter { it.isNotEmpty() }
            .joinToString(" ") { w -> w.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() } }
            .ifBlank { "Account" }
    }
}
