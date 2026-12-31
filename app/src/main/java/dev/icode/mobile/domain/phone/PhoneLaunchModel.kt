package dev.icode.mobile.domain.phone

import org.json.JSONArray
import org.json.JSONObject

/** Typed Android intent extra supported by `PhoneIntentLauncher` (#85). */
sealed interface LaunchExtraValue {
    data class Text(val value: String) : LaunchExtraValue
    data class IntValue(val value: Int) : LaunchExtraValue
    data class LongValue(val value: Long) : LaunchExtraValue
    data class BoolValue(val value: Boolean) : LaunchExtraValue
    data class DoubleValue(val value: Double) : LaunchExtraValue
}

/** Unified request model backing `phone_launch`, `phone_open_app`, and `phone_open` (#85). */
data class LaunchRequest(
    val packageName: String? = null,
    val component: String? = null,
    val label: String? = null,
    val action: String? = null,
    val categories: List<String> = emptyList(),
    val dataUri: String? = null,
    val mimeType: String? = null,
    val filePath: String? = null,
    val extras: Map<String, LaunchExtraValue> = emptyMap(),
    val settings: String? = null,
    val settingsApp: String? = null,
    val resolveOnly: Boolean = false,
    val useChooser: Boolean = false,
    val chooserTitle: String? = null,
    val probeDuplicates: Boolean = false,
    val verifyForeground: Boolean = true,
) {
    val hasExplicitIntent: Boolean
        get() = !action.isNullOrBlank() || !dataUri.isNullOrBlank() || !filePath.isNullOrBlank() || !settings.isNullOrBlank()

    /** It brings an app to the front, as a tap on its icon does: it gives the app nothing, and names no page of it. */
    val onlyOpens: Boolean
        get() = !hasExplicitIntent && settingsApp.isNullOrBlank() && component.isNullOrBlank() && extras.isEmpty()
}

/** Concrete Android handler returned by intent resolution. */
data class ResolvedHandler(
    val packageName: String,
    val activity: String,
    val label: String,
    val exported: Boolean = true,
) {
    fun toCandidate(): PhoneCandidate = PhoneCandidate(packageName = packageName, label = label, activity = activity)
}

/** Outcome for one candidate inspected during a bounded read-only duplicate probe. */
data class DuplicateProbeEntry(
    val packageName: String,
    val label: String,
    val versionName: String? = null,
    val verified: Boolean = false,
    val foregroundPackage: String? = null,
    val windowTitle: String? = null,
    val error: String? = null,
)

/** Structured result returned by `PhoneIntentLauncher.launch`. */
data class LaunchResult(
    val mode: String,
    val summary: String,
    val launchedPackage: String? = null,
    val launchedComponent: String? = null,
    val verified: Boolean = false,
    val foregroundPackage: String? = null,
    val foregroundActivity: String? = null,
    val chooserRequired: Boolean = false,
    val handlers: List<ResolvedHandler> = emptyList(),
    val probeEntries: List<DuplicateProbeEntry> = emptyList(),
    val note: String? = null,
) {
    fun format(): String = buildString {
        append(summary)
        if (!launchedPackage.isNullOrBlank()) append("\npackage: ").append(launchedPackage)
        if (!launchedComponent.isNullOrBlank()) append("\ncomponent: ").append(launchedComponent)
        if (mode != "resolve" && mode != "probe") append("\nverified: ").append(verified)
        if (!foregroundPackage.isNullOrBlank()) {
            append("\nforeground: ").append(foregroundPackage)
            if (!foregroundActivity.isNullOrBlank()) append('/').append(foregroundActivity)
        }
        if (chooserRequired) append("\nchooser_required: true")
        if (handlers.isNotEmpty()) {
            append("\nhandlers:")
            handlers.forEach { h ->
                append("\n- ").append(h.label).append(" (").append(h.packageName).append('/').append(h.activity).append(')')
                if (!h.exported) append(" [not exported]")
            }
        }
        if (probeEntries.isNotEmpty()) {
            append("\nprobe:")
            probeEntries.forEach { p ->
                append("\n- ").append(p.label).append(" (").append(p.packageName)
                if (!p.versionName.isNullOrBlank()) append(" v").append(p.versionName)
                append("): ")
                if (p.error != null) append(p.error)
                else {
                    append(if (p.verified) "verified" else "unverified")
                    if (!p.windowTitle.isNullOrBlank()) append(" · title=\"").append(p.windowTitle).append('"')
                }
            }
        }
        if (!note.isNullOrBlank()) append("\nnote: ").append(note)
    }
}

/** Pure JVM rules for action normalization, URI safety, label disambiguation, extras, and handler classification (#85). */
object PhoneLaunchRules {
    private val ACTION_ALIASES = mapOf(
        "view" to "android.intent.action.VIEW",
        "send" to "android.intent.action.SEND",
        "share" to "android.intent.action.SEND",
        "insert" to "android.intent.action.INSERT",
        "edit" to "android.intent.action.EDIT",
        "dial" to "android.intent.action.DIAL",
        "sendto" to "android.intent.action.SENDTO",
        "main" to "android.intent.action.MAIN",
    )

    private val ALLOWED_SCHEMES = setOf(
        "http", "https", "tel", "sms", "smsto", "mailto", "geo", "market",
        "content", "package", "whatsapp", "tg", "spotify", "youtube",
    )

    fun normalizeAction(raw: String): String {
        val trimmed = raw.trim()
        return ACTION_ALIASES[trimmed.lowercase()] ?: trimmed
    }

    /** Validates URI schemes, forbidding raw `file://` and script URIs cleanly with `UNSUPPORTED_TYPE`. */
    fun validateUri(rawUri: String): PhoneStepOutcome.Error? {
        val trimmed = rawUri.trim()
        val colon = trimmed.indexOf(':')
        if (colon <= 0) {
            return PhoneStepOutcome.Error(
                code = PhoneErrorCode.UNSUPPORTED_TYPE,
                message = "Invalid URI “$trimmed”: missing scheme",
                layer = ControlLayer.Internal,
            )
        }
        val scheme = trimmed.substring(0, colon).lowercase()
        if (scheme == "file") {
            return PhoneStepOutcome.Error(
                code = PhoneErrorCode.UNSUPPORTED_TYPE,
                message = "Raw file:// URIs are blocked: give the file by its path, and iCode lets the other app read it",
                layer = ControlLayer.Internal,
                recovery = "Give the path as the file, not as a link",
            )
        }
        if (scheme !in ALLOWED_SCHEMES) {
            return PhoneStepOutcome.Error(
                code = PhoneErrorCode.UNSUPPORTED_TYPE,
                message = "Unsupported URI scheme “$scheme”",
                layer = ControlLayer.Internal,
                recovery = "Allowed schemes: ${ALLOWED_SCHEMES.sorted().joinToString(", ")}",
            )
        }
        return null
    }

    /** Parses `pkg/cls` or `pkg/.RelativeClass` into `(packageName, fullClassName)`. */
    fun parseComponent(raw: String, fallbackPackage: String? = null): Pair<String, String>? {
        val trimmed = raw.trim()
        val slash = trimmed.indexOf('/')
        return if (slash > 0) {
            val pkg = trimmed.substring(0, slash).trim()
            val cls = trimmed.substring(slash + 1).trim()
            if (pkg.isEmpty() || cls.isEmpty()) return null
            val full = if (cls.startsWith(".")) pkg + cls else cls
            pkg to full
        } else if (!fallbackPackage.isNullOrBlank() && trimmed.isNotEmpty()) {
            val pkg = fallbackPackage.trim()
            val full = if (trimmed.startsWith(".")) pkg + trimmed else trimmed
            pkg to full
        } else {
            null
        }
    }

    /** Exact > prefix > substring match returning all distinct canonical packages in the winning tier. */
    fun matchLabelCandidates(label: String, entries: List<PackageEntry>): List<PackageEntry> {
        val wanted = label.trim()
        if (wanted.isEmpty()) return emptyList()
        val tiers = listOf<(PackageEntry) -> Boolean>(
            { it.label.equals(wanted, ignoreCase = true) || it.packageName.equals(wanted, ignoreCase = true) },
            { it.label.startsWith(wanted, ignoreCase = true) },
            { it.label.contains(wanted, ignoreCase = true) },
        )
        tiers.forEach { predicate ->
            val hits = entries.filter(predicate).distinctBy { it.packageName }.sortedBy { it.packageName }
            if (hits.isNotEmpty()) return hits
        }
        return emptyList()
    }

    /** Returns `NOT_FOUND` (0), `null` (1), or `AMBIGUOUS` with all canonical candidates (>= 2). */
    fun disambiguate(label: String, candidates: List<PackageEntry>): PhoneStepOutcome.Error? = when {
        candidates.isEmpty() -> PhoneStepOutcome.Error(
            code = PhoneErrorCode.NOT_FOUND,
            message = "No installed app matches “$label”",
            layer = ControlLayer.Internal,
            recovery = "List the installed apps to see their names",
        )
        candidates.size > 1 -> PhoneStepOutcome.Error(
            code = PhoneErrorCode.AMBIGUOUS,
            message = "Multiple apps match “$label” — refusing to guess",
            layer = ControlLayer.Internal,
            candidates = candidates.map(PackageEntry::toCandidate),
            recovery = "Name the one that is meant by its package, or probe the duplicates to tell them apart",
        )
        else -> null
    }

    /** Parses typed intent extras from JSON object `{key: value}` or `{key: {type, value}}`. */
    fun parseExtras(raw: JSONObject?): Map<String, LaunchExtraValue> {
        if (raw == null || raw.length() == 0) return emptyMap()
        val out = LinkedHashMap<String, LaunchExtraValue>()
        val keys = raw.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = raw.get(key)
            out[key] = parseSingleExtra(key, value)
        }
        return out
    }

    private fun parseSingleExtra(key: String, value: Any?): LaunchExtraValue = when (value) {
        is String -> LaunchExtraValue.Text(value)
        is Boolean -> LaunchExtraValue.BoolValue(value)
        is Int -> LaunchExtraValue.IntValue(value)
        is Long -> LaunchExtraValue.LongValue(value)
        is Double -> LaunchExtraValue.DoubleValue(value)
        is Float -> LaunchExtraValue.DoubleValue(value.toDouble())
        is JSONObject -> {
            val type = value.optString("type").trim().lowercase()
            if (!value.has("value") || value.isNull("value")) unsupportedExtra(key, "missing value")
            when (type) {
                "string", "text" -> LaunchExtraValue.Text(value.optString("value"))
                "int", "integer" -> LaunchExtraValue.IntValue(value.optInt("value"))
                "long" -> LaunchExtraValue.LongValue(value.optLong("value"))
                "bool", "boolean" -> LaunchExtraValue.BoolValue(value.optBoolean("value"))
                "double", "float", "number" -> LaunchExtraValue.DoubleValue(value.optDouble("value"))
                else -> unsupportedExtra(key, "type “$type”")
            }
        }
        is JSONArray -> unsupportedExtra(key, "JSON arrays")
        else -> unsupportedExtra(key, value?.javaClass?.simpleName ?: "null")
    }

    private fun unsupportedExtra(key: String, reason: String): Nothing = throw PhoneControlException(
        PhoneStepOutcome.Error(
            code = PhoneErrorCode.UNSUPPORTED_TYPE,
            message = "Unsupported extra “$key”: $reason",
            layer = ControlLayer.Internal,
            recovery = "Supported extra types: string, int, long, boolean, double",
        ),
    )

    /** Resolves chooser / ambiguity state from `PackageManager` query results without guessing. */
    fun isChooserResolver(defaultPackage: String?, handlers: List<ResolvedHandler>): Boolean =
        handlers.size > 1 && (defaultPackage == null || defaultPackage == "android")
}
