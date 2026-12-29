package dev.icode.mobile.data.phone

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import dev.icode.mobile.domain.phone.*
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Single authoritative launcher and intent resolver (#85). Backs `phone_launch`,
 * `phone_open_app`, and `phone_open` with typed errors, FileProvider grants, exported checks,
 * duplicate disambiguation, optional read-only duplicate probing, and #83 foreground verification.
 */
internal class PhoneIntentLauncher(
    context: Context,
    private val catalog: PhonePackageCatalog,
    private val observer: PhoneSnapshotObserver,
) {
    private val app = context.applicationContext
    private val pm: PackageManager = app.packageManager

    suspend fun launch(request: LaunchRequest): LaunchResult = when {
        request.probeDuplicates -> probeDuplicates(request)
        !request.settings.isNullOrBlank() || !request.settingsApp.isNullOrBlank() -> launchSettings(request)
        request.hasExplicitIntent -> launchIntent(request)
        !request.component.isNullOrBlank() -> launchComponent(request)
        !request.packageName.isNullOrBlank() -> launchPackage(request)
        !request.label.isNullOrBlank() -> launchPackage(named(request))
        else -> fail(PhoneErrorCode.UNSUPPORTED_TYPE, "Provide package_name, component, label, settings, action, data_uri, or file_path")
    }

    /** Backward-compatible `phone_open_app` entry point delegating directly to [launch]. */
    suspend fun openApp(name: String): LaunchResult = launch(LaunchRequest(label = name, verifyForeground = false))

    /** Backward-compatible `phone_open(link=...)` entry point delegating directly to [launch]. */
    suspend fun openLink(link: String): LaunchResult =
        launch(LaunchRequest(action = Intent.ACTION_VIEW, dataUri = link, useChooser = true, verifyForeground = false))

    /** Backward-compatible `phone_open(settings=..., app=...)` entry point delegating directly to [launch]. */
    suspend fun openSettings(name: String, appName: String?): LaunchResult =
        launch(LaunchRequest(settings = name, settingsApp = appName, verifyForeground = false))

    private suspend fun launchPackage(request: LaunchRequest): LaunchResult {
        val pkg = request.packageName!!.trim()
        val intent = pm.getLaunchIntentForPackage(pkg)
            ?: if (pkg == SETTINGS_PACKAGE) Intent(Settings.ACTION_SETTINGS)
            else fail(PhoneErrorCode.NOT_FOUND, "Package “$pkg” has no launchable activity", "List the installed apps to see their packages")
        if (request.resolveOnly) return resolveOnly(intent, "Resolved package $pkg")
        val targetComponent = intent.component?.flattenToShortString()
        startChecked(intent)
        return verifiedResult("package", "Opened $pkg", pkg, targetComponent, request.verifyForeground)
    }

    private suspend fun launchComponent(request: LaunchRequest): LaunchResult {
        val (pkg, cls) = PhoneLaunchRules.parseComponent(request.component!!, request.packageName)
            ?: fail(PhoneErrorCode.UNSUPPORTED_TYPE, "Component must be formatted as package/activity or package/.Activity")
        val component = ComponentName(pkg, cls)
        val info = runCatching { pm.getActivityInfo(component, 0) }.getOrNull()
            ?: fail(PhoneErrorCode.NOT_FOUND, "Component ${component.flattenToShortString()} was not found")
        if (!info.exported) {
            fail(PhoneErrorCode.NOT_EXPORTED, "Component ${component.flattenToShortString()} is not exported (android:exported=false)", "Use an exported entry activity or launch the package itself")
        }
        val intent = Intent().setComponent(component)
        applyOptionalIntentFields(intent, request)
        if (request.resolveOnly) return resolveOnly(intent, "Resolved component ${component.flattenToShortString()}")
        startChecked(intent)
        return verifiedResult("component", "Opened ${component.flattenToShortString()}", pkg, component.flattenToShortString(), request.verifyForeground)
    }

    /** [request] with the package of the one app it names; refuses a name of none or of several. */
    private suspend fun named(request: LaunchRequest): LaunchRequest {
        val label = request.label!!.trim()
        val candidates = lookupCandidates(label)
        PhoneLaunchRules.disambiguate(label, candidates)?.let { throw PhoneControlException(it) }
        return request.copy(packageName = candidates.single().packageName, label = null)
    }

    private suspend fun launchSettings(request: LaunchRequest): LaunchResult {
        val appQuery = request.settingsApp?.trim()?.takeIf { it.isNotEmpty() }
        val intent = if (appQuery != null) {
            val candidates = lookupCandidates(appQuery)
            PhoneLaunchRules.disambiguate(appQuery, candidates)?.let { throw PhoneControlException(it) }
            Intent(PhonePlaces.APP_INFO, Uri.fromParts("package", candidates.single().packageName, null))
        } else {
            val name = request.settings.orEmpty().trim()
            val page = PhonePlaces.settings(name)
                ?: fail(PhoneErrorCode.NOT_FOUND, "No Settings page called “$name”", "Pages: ${PhonePlaces.SETTINGS.joinToString { it.name }}")
            Intent(page.action)
        }
        if (request.resolveOnly) return resolveOnly(intent, "Resolved Settings intent")
        startChecked(intent)
        val label = if (appQuery != null) "Opened App info of $appQuery" else "Opened ${request.settings}"
        return verifiedResult("settings", label, SETTINGS_PACKAGE, intent.action, request.verifyForeground)
    }

    private suspend fun launchIntent(given: LaunchRequest): LaunchResult {
        // An app that is named with it is the one it goes to, by whichever of its names.
        val component = given.component?.takeIf(String::isNotBlank)?.let {
            PhoneLaunchRules.parseComponent(it, given.packageName) ?: fail(PhoneErrorCode.UNSUPPORTED_TYPE, "Component must be formatted as package/activity or package/.Activity")
        }
        val request = if (component == null && given.packageName.isNullOrBlank() && !given.label.isNullOrBlank()) named(given) else given
        val action = PhoneLaunchRules.normalizeAction(request.action ?: if (!request.filePath.isNullOrBlank()) Intent.ACTION_SEND else Intent.ACTION_VIEW)
        val intent = Intent(action)
        applyOptionalIntentFields(intent, request)
        component?.let { (pkg, activity) -> intent.setClassName(pkg, activity) }
        val handlers = queryHandlers(intent)
        if (handlers.isEmpty()) fail(PhoneErrorCode.NOT_FOUND, "No installed app can handle intent action=$action")
        val exportedHandlers = handlers.filter { it.exported }
        if (exportedHandlers.isEmpty()) fail(PhoneErrorCode.NOT_EXPORTED, "Matching handlers for $action are not exported")
        val defaultPkg = defaultHandler(intent)
        val chooserRequired = PhoneLaunchRules.isChooserResolver(defaultPkg, exportedHandlers)
        if (request.resolveOnly) {
            return LaunchResult(
                mode = "resolve",
                summary = if (chooserRequired) "Multiple handlers match (chooser required)" else "Resolved ${exportedHandlers.first().packageName}",
                launchedPackage = defaultPkg?.takeUnless { it == "android" },
                chooserRequired = chooserRequired,
                handlers = exportedHandlers,
            )
        }
        if (chooserRequired && !request.useChooser) {
            throw PhoneControlException(
                PhoneStepOutcome.Error(PhoneErrorCode.AMBIGUOUS, "Multiple handlers match without a default — chooser required", ControlLayer.Internal, candidates = exportedHandlers.map(ResolvedHandler::toCandidate), recovery = "Pass package_name, component, or use_chooser=true"),
            )
        }
        if (request.useChooser && chooserRequired) {
            startChecked(Intent.createChooser(intent, request.chooserTitle ?: "Open with"))
            return LaunchResult("chooser", "Opened chooser for $action", chooserRequired = true, handlers = exportedHandlers, note = "System chooser shown; user selects the target app")
        }
        startChecked(intent)
        val expectedPkg = component?.first ?: request.packageName ?: defaultPkg?.takeUnless { it == "android" } ?: exportedHandlers.singleOrNull()?.packageName
        return verifiedResult("intent", "Launched $action", expectedPkg, intent.component?.flattenToShortString(), request.verifyForeground, exportedHandlers)
    }

    private suspend fun probeDuplicates(request: LaunchRequest): LaunchResult {
        val label = request.label?.trim().orEmpty()
        val candidates = if (label.isNotEmpty()) lookupCandidates(label) else listOfNotNull(catalog.findByPackage(request.packageName?.trim().orEmpty()))
        if (candidates.isEmpty()) fail(PhoneErrorCode.NOT_FOUND, "No candidates found to probe")
        val probed = candidates.take(MAX_PROBE_CANDIDATES).map { candidate ->
            currentCoroutineContext().ensureActive()
            val intent = pm.getLaunchIntentForPackage(candidate.packageName)
            DuplicateProbeEntry(
                packageName = candidate.packageName,
                label = candidate.label,
                versionName = candidate.versionName,
                verified = intent != null,
                windowTitle = intent?.component?.flattenToShortString(),
                error = if (intent == null) "no launcher activity" else null,
            )
        }
        return LaunchResult("probe", "Read-only probe inspected ${probed.size} candidate(s)", probeEntries = probed, note = "Read-only PackageManager metadata probe — no apps were launched.")
    }

    private fun applyOptionalIntentFields(intent: Intent, request: LaunchRequest) {
        request.categories.forEach { cat -> if (cat.isNotBlank()) intent.addCategory(cat.trim()) }
        request.packageName?.trim()?.takeIf { it.isNotEmpty() }?.let(intent::setPackage)
        val uriStr = request.dataUri?.trim()?.takeIf { it.isNotEmpty() }
        val mime = request.mimeType?.trim()?.takeIf { it.isNotEmpty() }
        if (uriStr != null) {
            PhoneLaunchRules.validateUri(uriStr)?.let { throw PhoneControlException(it) }
            val uri = Uri.parse(uriStr)
            if (mime != null) intent.setDataAndType(uri, mime) else intent.data = uri
        } else if (mime != null) {
            intent.type = mime
        }
        request.filePath?.trim()?.takeIf { it.isNotEmpty() }?.let { rawPath ->
            val file = File(rawPath)
            if (!file.exists() || !file.isFile) fail(PhoneErrorCode.NOT_FOUND, "File not found: $rawPath")
            val contentUri = runCatching { FileProvider.getUriForFile(app, "${app.packageName}.files", file) }
                .getOrElse { fail(PhoneErrorCode.PERMISSION_DENIED, "File is outside FileProvider shared roots: $rawPath") }
            val resolvedMime = mime ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"
            if (intent.action == Intent.ACTION_SEND) {
                intent.type = resolvedMime
                intent.putExtra(Intent.EXTRA_STREAM, contentUri)
            } else {
                intent.setDataAndType(contentUri, resolvedMime)
            }
            intent.clipData = ClipData.newRawUri(file.name, contentUri)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        request.extras.forEach { (key, value) ->
            when (value) {
                is LaunchExtraValue.Text -> intent.putExtra(key, value.value)
                is LaunchExtraValue.IntValue -> intent.putExtra(key, value.value)
                is LaunchExtraValue.LongValue -> intent.putExtra(key, value.value)
                is LaunchExtraValue.BoolValue -> intent.putExtra(key, value.value)
                is LaunchExtraValue.DoubleValue -> intent.putExtra(key, value.value)
            }
        }
    }

    private suspend fun lookupCandidates(label: String): List<PackageEntry> {
        val initial = catalog.query(PackageCatalogQuery(query = label, includeNonLauncher = false, includeSystem = true, limit = 200)).entries
        PhoneLaunchRules.matchLabelCandidates(label, initial).takeIf { it.isNotEmpty() }?.let { return it }
        val refreshed = catalog.query(PackageCatalogQuery(query = label, includeNonLauncher = false, includeSystem = true, forceRefresh = true, limit = 200)).entries
        return PhoneLaunchRules.matchLabelCandidates(label, refreshed)
    }

    private fun queryHandlers(intent: Intent): List<ResolvedHandler> {
        val raw = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            .ifEmpty { pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY) }
        return raw.mapNotNull { info ->
            val act = info.activityInfo ?: return@mapNotNull null
            ResolvedHandler(act.packageName, act.name, info.loadLabel(pm).toString().ifBlank { act.packageName }, act.exported)
        }.distinctBy { "${it.packageName}/${it.activity}" }
    }

    private fun defaultHandler(intent: Intent): String? =
        runCatching { pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName }.getOrNull()

    private fun resolveOnly(intent: Intent, summary: String): LaunchResult {
        val handlers = queryHandlers(intent)
        if (handlers.isEmpty()) fail(PhoneErrorCode.NOT_FOUND, "No handler found for intent")
        val defaultPkg = defaultHandler(intent)
        return LaunchResult("resolve", summary, defaultPkg?.takeUnless { it == "android" }, chooserRequired = PhoneLaunchRules.isChooserResolver(defaultPkg, handlers), handlers = handlers)
    }

    private fun startChecked(intent: Intent) {
        try {
            app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        } catch (_: ActivityNotFoundException) {
            fail(PhoneErrorCode.NOT_FOUND, "Nothing on this phone opens that")
        } catch (_: SecurityException) {
            fail(PhoneErrorCode.NOT_EXPORTED, "Android refused to launch that component or intent")
        }
    }

    private suspend fun verifiedResult(
        mode: String,
        summary: String,
        expectedPkg: String?,
        component: String?,
        verifyForeground: Boolean,
        handlers: List<ResolvedHandler> = emptyList(),
    ): LaunchResult {
        if (!verifyForeground || PhoneService.current.value == null || expectedPkg.isNullOrBlank()) {
            val note = if (PhoneService.current.value == null) "Phone Control service off — foreground match not verified" else null
            return LaunchResult(mode, summary, expectedPkg, component, verified = false, handlers = handlers, note = note)
        }
        val snap = awaitForeground(expectedPkg)
        if (snap != null && (snap.packageName == "android" || snap.packageName in PERMISSION_PKGS ||
                snap.activity?.contains("Resolver", true) == true || snap.activity?.contains("Chooser", true) == true)
        ) {
            return LaunchResult(
                mode, summary, expectedPkg, component, verified = false,
                foregroundPackage = snap.packageName, foregroundActivity = snap.activity,
                chooserRequired = snap.packageName == "android", handlers = handlers,
                note = "System chooser or permission dialog appeared (${snap.packageName}); user action required.",
            )
        }
        if (snap == null || snap.packageName != expectedPkg) {
            fail(PhoneErrorCode.VERIFY_FAILED, "Expected foreground $expectedPkg after launch, but observed ${snap?.packageName ?: "unknown"}", "Check if a permission dialog, chooser, or lock screen intercepted the launch")
        }
        return LaunchResult(mode, summary, expectedPkg, component, verified = true, foregroundPackage = snap.packageName, foregroundActivity = snap.activity, handlers = handlers)
    }

    private suspend fun awaitForeground(expectedPkg: String): ForegroundSnapshot? {
        val deadline = SystemClock.uptimeMillis() + VERIFY_TIMEOUT_MS
        var last: ForegroundSnapshot? = null
        while (SystemClock.uptimeMillis() < deadline) {
            currentCoroutineContext().ensureActive()
            last = runCatching { observer.foreground() }.getOrNull()
            if (last?.packageName == expectedPkg) return last
            val svc = PhoneService.current.value
            val seen = svc?.lastEvent ?: 0L
            if (svc != null) withTimeoutOrNull(VERIFY_POLL_MS) { svc.eventTicks.first { it > seen } } else delay(VERIFY_POLL_MS)
        }
        return last
    }

    private fun fail(code: PhoneErrorCode, message: String, recovery: String? = null): Nothing =
        throw PhoneControlException(PhoneStepOutcome.Error(code, message, ControlLayer.Internal, recovery = recovery))

    private companion object {
        const val SETTINGS_PACKAGE = "com.android.settings"
        val PERMISSION_PKGS = setOf("com.google.android.permissioncontroller", "com.android.permissioncontroller")
        const val MAX_PROBE_CANDIDATES = 5
        const val VERIFY_TIMEOUT_MS = 2_500L
        const val VERIFY_POLL_MS = 150L
    }
}
