package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.data.assistant.AssistantPlaceActor
import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AssistantElsewhere
import dev.icode.mobile.domain.AssistantPermissions
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.ControlTier
import dev.icode.mobile.domain.phone.DeviceControlState
import dev.icode.mobile.domain.phone.LaunchRequest
import dev.icode.mobile.domain.phone.PackageCatalogQuery
import dev.icode.mobile.domain.phone.PhoneCapabilityMatrix
import dev.icode.mobile.domain.phone.PhoneControlException
import dev.icode.mobile.domain.phone.PhoneControlRouter
import dev.icode.mobile.domain.phone.PhoneErrorCode
import dev.icode.mobile.domain.phone.PhoneLaunchRules
import dev.icode.mobile.domain.phone.PhonePolicyCategory
import dev.icode.mobile.domain.phone.PhoneStepOutcome
import dev.icode.mobile.domain.phone.RouteRequest
import dev.icode.mobile.domain.phone.VerificationClass
import kotlin.coroutines.cancellation.CancellationException
import org.json.JSONArray
import org.json.JSONObject

/**
 * Internal & capability-matrix tools shared identically by native Assistant and all coding agents
 * via [AssistantToolbox] and [dev.icode.mobile.data.agents.AgentMcpBridge] (#81–#86).
 */
internal class PhoneInternalTools(
    private val phone: PhoneControl,
    private val step: AssistantStep,
    private val policy: () -> AgentPolicy = { AgentPolicy() },
) {
    fun all(): List<AssistantTool> = listOf(CapabilitiesTool(), ForegroundTool(), PackagesTool(), LaunchTool(), PhoneClipboardTool(phone, this), PhoneSettingsTool(phone, this), PhoneNotificationsTool(phone, this), PhoneMediaTool(phone, this), PhonePackageOpsTool(phone, this))

    /** CapabilityStatus.Ready internal tools usable even when the Accessibility Service is off (#81). */
    fun readyTools(): List<AssistantTool> = listOf(CapabilitiesTool(), PackagesTool(), LaunchTool(), PhoneClipboardTool(phone, this), PhoneSettingsTool(phone, this), PhoneNotificationsTool(phone, this), PhoneMediaTool(phone, this), PhonePackageOpsTool(phone, this))

    /** Evaluates [PhoneControlRouter.route] for read-only tools and throws on blocked preconditions. */
    fun checkRoute(toolName: String, arguments: JSONObject = JSONObject()) {
        val spec = specFor(toolName, arguments) ?: return
        val decision = PhoneControlRouter.route(
            RouteRequest(spec.id, hasCanonicalTarget = spec.layer == ControlLayer.Internal),
            DeviceControlState(phone.on, phone.shizukuReady, phone.isICodeForeground, phone.isScreenLocked),
            policy().phoneTiers,
        )
        decision.blocked?.let { err ->
            val safeTarget = PhoneSummaries.auditSummary(toolName, arguments, phone.latest)
            phone.audit?.record(spec.layer, toolName, safeTarget, decision.tier, spec.verification, "blocked", err.code.wire)
            throw AssistantToolException(err.format())
        }
    }

    /** Routes, emits redacted live narration, and records one bounded redacted audit entry. */
    suspend fun narrateAndAudit(toolName: String, arguments: JSONObject, summary: String, block: suspend () -> String): String {
        val spec = specFor(toolName, arguments)
        val safeTarget = PhoneSummaries.auditSummary(toolName, arguments, phone.latest)
        val decision = spec?.let {
            PhoneControlRouter.route(
                RouteRequest(it.id, hasCanonicalTarget = it.layer == ControlLayer.Internal),
                DeviceControlState(phone.on, phone.shizukuReady, phone.isICodeForeground, phone.isScreenLocked),
                policy().phoneTiers,
            )
        }
        val layer = decision?.layer ?: spec?.layer ?: ControlLayer.Ui
        val tier = decision?.tier ?: spec?.let { policy().tierFor(it.policyCategory) } ?: ControlTier.Notify
        val verify = decision?.verification ?: spec?.verification ?: VerificationClass.None
        decision?.blocked?.let { err ->
            phone.audit?.record(layer, toolName, safeTarget, tier, verify, "blocked", err.code.wire)
            throw AssistantToolException(err.format())
        }
        if (tier != ControlTier.Free) step.progress(PhoneControlRouter.narrate(layer, safeTarget))
        return try {
            val result = block()
            phone.audit?.record(layer, toolName, safeTarget, tier, verify, "ok")
            if (tier != ControlTier.Free) step.progress(PhoneControlRouter.narrate(layer, safeTarget, outcome = "ok"))
            result
        } catch (cancelled: CancellationException) {
            phone.audit?.record(layer, toolName, safeTarget, tier, verify, "interrupted", PhoneErrorCode.USER_INTERRUPTED.wire)
            throw cancelled
        } catch (error: PhoneControlException) {
            phone.audit?.record(layer, toolName, safeTarget, tier, verify, "blocked", error.error.code.wire)
            throw AssistantToolException(error.message ?: error.error.format())
        } catch (failed: Throwable) {
            val interrupted = failed.message.orEmpty().startsWith("[${PhoneErrorCode.USER_INTERRUPTED.wire}]")
            phone.audit?.record(layer, toolName, safeTarget, tier, verify, if (interrupted) "interrupted" else "failed", failed.javaClass.simpleName)
            throw failed
        }
    }

    private fun specFor(toolName: String, arguments: JSONObject) = PhoneCapabilityMatrix.forTool(
        toolName = toolName,
        action = arguments.optString("action").takeIf { it.isNotBlank() },
        hasIntent = arguments.optString("link").isNotBlank() || arguments.optString("action").isNotBlank() ||
            arguments.optString("data_uri").isNotBlank() || arguments.optString("file_path").isNotBlank(),
        resolveOnly = arguments.optBoolean("resolve_only", false),
    )

    private inner class ForegroundTool : AssistantTool {
        override val name = AssistantToolName.PhoneForeground.id
        override val description =
            "Instant, zero-observation query returning the foreground app package, label, activity, window title, " +
                "focus state, lock state, and monotonic snapshot_version for freshness checks."
        override val parameters = emptyList<AssistantParameter>()
        override val kind = AssistantToolKind.Read

        override fun summary(arguments: JSONObject): String = "Check foreground app"

        override suspend fun run(arguments: JSONObject): String {
            checkRoute(name, arguments)
            val snap = try {
                phone.foreground()
            } catch (error: PhoneControlException) {
                throw AssistantToolException(error.message ?: error.error.format())
            }
            val tier = policy().tierFor(PhonePolicyCategory.ForegroundQuery)
            if (tier != ControlTier.Free) {
                phone.audit?.record(ControlLayer.Internal, name, snap.packageName, tier, VerificationClass.None, "ok", "v${snap.snapshotVersion}")
            }
            return snap.format()
        }
    }

    private inner class PackagesTool : AssistantTool {
        override val name = AssistantToolName.PhonePackages.id
        override val description =
            "Lists, searches, or inspects installed Android packages with zero screen observations. Returns canonical " +
                "package IDs, version name/code, enabled state, launcher activity, installer, duplicate labels, and " +
                "honest visibility_complete status. No QUERY_ALL_PACKAGES; set use_shizuku=true only when Shizuku is ready."
        override val parameters = listOf(
            AssistantParameter("query", "Optional label or package search filter", AssistantParameterType.Text, required = false),
            AssistantParameter("package_name", "Exact canonical package ID to inspect", AssistantParameterType.Text, required = false),
            AssistantParameter("include_non_launcher", "Include packages without a launcher activity (default true)", AssistantParameterType.Boolean, required = false),
            AssistantParameter("include_system", "Include system packages (default false)", AssistantParameterType.Boolean, required = false),
            AssistantParameter("use_shizuku", "Augment via Shizuku pm list packages when ready (default false)", AssistantParameterType.Boolean, required = false),
            AssistantParameter("force_refresh", "Force bypassing the package cache (default false)", AssistantParameterType.Boolean, required = false),
            AssistantParameter("limit", "Maximum rows to return (1..200, default 50)", AssistantParameterType.Integer, required = false),
        )
        override val kind = AssistantToolKind.Read

        override fun summary(arguments: JSONObject): String {
            val target = arguments.textOrNull("package_name") ?: arguments.textOrNull("query")
            return if (target != null) "Look up apps matching “$target”" else "List installed apps"
        }

        override suspend fun run(arguments: JSONObject): String {
            val request = PackageCatalogQuery(
                query = arguments.textOrNull("query"),
                packageName = arguments.textOrNull("package_name"),
                includeNonLauncher = arguments.optBoolean("include_non_launcher", true),
                includeSystem = arguments.optBoolean("include_system", false),
                useShizuku = arguments.optBoolean("use_shizuku", false),
                forceRefresh = arguments.optBoolean("force_refresh", false),
                limit = if (arguments.has("limit")) arguments.optInt("limit", PackageCatalogQuery.DEFAULT_LIMIT) else PackageCatalogQuery.DEFAULT_LIMIT,
            )
            return narrateAndAudit(name, arguments, summary(arguments)) {
                phone.packages(request).format()
            }
        }
    }

    private inner class LaunchTool : AssistantTool, AssistantPlaceActor {
        override val name = AssistantToolName.PhoneLaunch.id
        override val description =
            "Authoritative launcher and intent resolver: opens an app by canonical package_name, exported component, " +
                "unique label (ambiguous labels return candidates without guessing), Settings page, or typed Android intent " +
                "(action, categories, data_uri, mime_type, file_path via FileProvider, typed extras). Supports resolve_only, " +
                "use_chooser, and read-only probe_duplicates. Verifies foreground match via #83 when Phone Control is on."
        override val parameters = listOf(
            AssistantParameter("package_name", "Canonical Android package ID", AssistantParameterType.Text, required = false),
            AssistantParameter("component", "Exported component (pkg/cls or pkg/.Cls)", AssistantParameterType.Text, required = false),
            AssistantParameter("label", "App label (returns AMBIGUOUS with candidates if multiple match)", AssistantParameterType.Text, required = false),
            AssistantParameter("action", "Intent action or alias (view, send/share, insert, dial, sendto)", AssistantParameterType.Text, required = false),
            AssistantParameter("categories", "Optional comma-separated intent categories", AssistantParameterType.Text, required = false),
            AssistantParameter("data_uri", "Safe URI (no raw file:// — use file_path instead)", AssistantParameterType.Text, required = false),
            AssistantParameter("mime_type", "Optional MIME type", AssistantParameterType.Text, required = false),
            AssistantParameter("file_path", "File to share/open via FileProvider content:// grant", AssistantParameterType.Text, required = false),
            AssistantParameter("extras", "Optional JSON object of typed extras (string, int, long, bool, double, or {type,value})", AssistantParameterType.Text, required = false),
            AssistantParameter("settings", "Settings page name", AssistantParameterType.Text, required = false),
            AssistantParameter("settings_app", "Target app name for App info page", AssistantParameterType.Text, required = false),
            AssistantParameter("resolve_only", "Resolve matching handlers without launching (default false)", AssistantParameterType.Boolean, required = false),
            AssistantParameter("use_chooser", "Launch Android chooser when multiple handlers match (default false)", AssistantParameterType.Boolean, required = false),
            AssistantParameter("chooser_title", "Optional chooser title", AssistantParameterType.Text, required = false),
            AssistantParameter("probe_duplicates", "Read-only probe of duplicate candidates (requires Phone Control)", AssistantParameterType.Boolean, required = false),
            AssistantParameter("verify_foreground", "Verify foreground package via #83 after launch (default true)", AssistantParameterType.Boolean, required = false),
        )
        override val kind = AssistantToolKind.Change
        override val buildsOn = ON_THE_PHONE

        override fun summary(arguments: JSONObject): String = PhoneSummaries.of(name, arguments, phone.latest)

        override fun place(arguments: JSONObject): AssistantElsewhere? {
            if (arguments.optBoolean("resolve_only", false)) return null
            val pkg = arguments.textOrNull("package_name")
            if (pkg != null) return AssistantElsewhere(phone.label(pkg), AssistantPermissions.appRoot(pkg), AssistantElsewhere.Kind.App)
            if (arguments.textOrNull("settings") != null || arguments.textOrNull("settings_app") != null) {
                return AssistantElsewhere("Settings", AssistantPermissions.appRoot("com.android.settings"), AssistantElsewhere.Kind.App)
            }
            if (arguments.textOrNull("data_uri") != null || arguments.textOrNull("action") != null || arguments.textOrNull("file_path") != null) {
                return AssistantElsewhere("Links", AssistantPermissions.appRoot("links"), AssistantElsewhere.Kind.App)
            }
            val label = arguments.textOrNull("label") ?: return null
            return phone.appNamed(label)?.let { (n, p) -> AssistantElsewhere(n, AssistantPermissions.appRoot(p), AssistantElsewhere.Kind.App) }
        }

        override suspend fun run(arguments: JSONObject): String {
            val extrasObj = arguments.optJSONObject("extras") ?: arguments.textOrNull("extras")?.let { raw ->
                runCatching { JSONObject(raw) }.getOrElse { throw AssistantToolException("extras must be valid JSON object") }
            }
            val rawCats = arguments.opt("categories")
            val categories = if (rawCats is JSONArray) {
                (0 until rawCats.length()).mapNotNull { rawCats.optString(it).takeIf(String::isNotBlank) }
            } else if (rawCats is String) {
                rawCats.split(',').map(String::trim).filter(String::isNotEmpty)
            } else {
                emptyList()
            }
            val req = LaunchRequest(
                packageName = arguments.textOrNull("package_name"),
                component = arguments.textOrNull("component"),
                label = arguments.textOrNull("label"),
                action = arguments.textOrNull("action"),
                categories = categories,
                dataUri = arguments.textOrNull("data_uri"),
                mimeType = arguments.textOrNull("mime_type"),
                filePath = arguments.textOrNull("file_path"),
                extras = PhoneLaunchRules.parseExtras(extrasObj),
                settings = arguments.textOrNull("settings"),
                settingsApp = arguments.textOrNull("settings_app"),
                resolveOnly = arguments.optBoolean("resolve_only", false),
                useChooser = arguments.optBoolean("use_chooser", false),
                chooserTitle = arguments.textOrNull("chooser_title"),
                probeDuplicates = arguments.optBoolean("probe_duplicates", false),
                verifyForeground = !arguments.has("verify_foreground") || arguments.optBoolean("verify_foreground", true),
            )
            return narrateAndAudit(name, arguments, summary(arguments)) { phone.launch(req).format() }
        }
    }

    private inner class CapabilitiesTool : AssistantTool {
        override val name = AssistantToolName.PhoneCapabilities.id
        override val description =
            "Lists iCode's phone-control capability matrix (Internal, UI, Cooperative, and deferred P1/P2), " +
                "active Settings tiers (free/notify/confirm/never), live service/Shizuku status, and optional recent redacted audit entries."
        override val parameters = listOf(
            AssistantParameter("filter", "Optional layer, policy category, or capability id filter", AssistantParameterType.Text, required = false),
            AssistantParameter("include_audit", "Include up to 10 recent redacted audit entries (default false)", AssistantParameterType.Boolean, required = false),
        )
        override val kind = AssistantToolKind.Read

        override fun summary(arguments: JSONObject): String = "Inspect phone capabilities"

        override suspend fun run(arguments: JSONObject): String {
            val currentPolicy = policy()
            val matrix = PhoneCapabilityMatrix.formatMatrix(
                tiers = currentPolicy.phoneTiers,
                serviceOn = phone.on,
                shizukuReady = phone.shizukuReady,
                categoryFilter = arguments.textOrNull("filter"),
                ownPackage = phone.ownPackage,
            )
            if (!arguments.optBoolean("include_audit", false)) return matrix
            val recent = phone.audit?.entries().orEmpty().take(10)
            if (recent.isEmpty()) return "$matrix\n\nRecent audit: (empty)"
            return buildString {
                appendLine(matrix)
                appendLine()
                appendLine("Recent audit (redacted):")
                recent.forEach { entry ->
                    append("- [").append(entry.layer.label).append("] ")
                        .append(entry.tool).append(" · ").append(entry.target)
                        .append(" · tier=").append(entry.tier.id)
                        .append(" · ").append(entry.outcome)
                    if (entry.detail.isNotEmpty()) append(" (").append(entry.detail).append(')')
                    appendLine()
                }
            }.trimEnd()
        }
    }
}

/** Shared helper returning a clean `PhoneStepOutcome.Error` for unavailable phone control. */
internal fun phoneOffError(layer: ControlLayer = ControlLayer.Ui): PhoneStepOutcome.Error =
    PhoneStepOutcome.Error(
        code = PhoneErrorCode.UNAVAILABLE,
        message = "Phone control is off: the user turns it on in iCode's Settings › Assistant › Phone control",
        layer = layer,
        recovery = "Ask the user to enable Phone Control in Settings",
    )
