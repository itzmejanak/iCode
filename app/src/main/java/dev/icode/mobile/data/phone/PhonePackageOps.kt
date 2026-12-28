package dev.icode.mobile.data.phone

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import dev.icode.mobile.data.android.ApkInstaller
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.PackageOpAction
import dev.icode.mobile.domain.phone.PackageOpRequest
import dev.icode.mobile.domain.phone.PackageOpResult
import dev.icode.mobile.domain.phone.PhoneControlException
import dev.icode.mobile.domain.phone.PhoneErrorCode
import dev.icode.mobile.domain.phone.PhonePackageOpsRules
import dev.icode.mobile.domain.phone.PhoneStepOutcome
import dev.icode.mobile.domain.phone.ShizukuState
import java.io.File
import kotlinx.coroutines.delay

/**
 * Legitimate Android package-management operations (`phone_package_ops`):
 * reuses [PhonePackageCatalog], [ApkInstaller] (system-confirmed `PackageInstaller` session),
 * Android `ACTION_DELETE` / App info intents, and optional Shizuku-only `am force-stop`.
 */
internal class PhonePackageOps(
    context: Context,
    private val catalog: PhonePackageCatalog,
    private val shizuku: ShizukuShell,
) {
    private val app = context.applicationContext
    private val installer = ApkInstaller(app)

    suspend fun execute(request: PackageOpRequest): PackageOpResult {
        PhonePackageOpsRules.validate(request, app.packageName)?.let { throw PhoneControlException(it) }
        return when (request.action) {
            PackageOpAction.Inspect -> inspect(request.packageName!!.trim())
            PackageOpAction.AppInfo -> openAppInfo(request.packageName!!.trim())
            PackageOpAction.VerifyState -> verifyState(request)
            PackageOpAction.Install -> installApk(request)
            PackageOpAction.Uninstall -> uninstallPackage(request)
            PackageOpAction.ForceStop -> forceStop(request.packageName!!.trim())
        }
    }

    private suspend fun inspect(pkg: String): PackageOpResult {
        val entry = catalog.findByPackage(pkg, forceRefresh = true)
            ?: return PackageOpResult(PackageOpAction.Inspect, "Package $pkg is not installed (or hidden by <queries>)", pkg, installed = false, verified = true)
        return PackageOpResult(
            action = PackageOpAction.Inspect,
            summary = "${entry.label} ($pkg) v${entry.versionName ?: "?"} · ${if (entry.enabled) "enabled" else "disabled"}${if (entry.isSystem) " · system" else ""}",
            packageName = pkg,
            installed = true,
            versionName = entry.versionName,
            versionCode = entry.versionCode,
            verified = true,
            note = "installer=${entry.installerPackage ?: "unknown"}, launcher=${entry.launcherActivity ?: "none"}",
        )
    }

    private fun openAppInfo(pkg: String): PackageOpResult {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }.onFailure { fail(PhoneErrorCode.NOT_FOUND, "Could not open App info for $pkg") }
        return PackageOpResult(PackageOpAction.AppInfo, "Opened App info for $pkg", pkg, verified = false)
    }

    private suspend fun verifyState(request: PackageOpRequest): PackageOpResult {
        val pkg = request.packageName!!.trim()
        val entry = catalog.findByPackage(pkg, forceRefresh = true)
        val installed = entry != null
        val expInstalled = request.expectedInstalled
        val expCode = request.expectedVersionCode
        val ok = (expInstalled == null || expInstalled == installed) &&
            (expCode == null || (entry?.versionCode == expCode))
        if (!ok) {
            fail(
                PhoneErrorCode.VERIFY_FAILED,
                "Package state mismatch for $pkg (installed=$installed, versionCode=${entry?.versionCode})",
            )
        }
        return PackageOpResult(PackageOpAction.VerifyState, "Verified package state for $pkg", pkg, installed, entry?.versionName, entry?.versionCode, verified = true)
    }

    private suspend fun installApk(request: PackageOpRequest): PackageOpResult {
        val apk = File(request.apkPath!!.trim())
        if (!apk.exists() || !apk.isFile) fail(PhoneErrorCode.NOT_FOUND, "APK file not found: ${apk.path}")
        if (!app.packageManager.canRequestPackageInstalls()) {
            fail(PhoneErrorCode.PERMISSION_DENIED, "Install unknown apps permission is not granted for ${app.packageName}")
        }
        val pkg = runCatching { app.packageManager.getPackageArchiveInfo(apk.path, 0)?.packageName }.getOrNull()
        installer.install(apk)
        catalog.invalidate()
        val entry = if (request.verify && !pkg.isNullOrBlank()) catalog.findByPackage(pkg, forceRefresh = true) else null
        val verified = request.verify && entry != null
        val note = when {
            !request.verify -> "Android confirmed the install through PackageInstaller (post-install catalog check skipped)."
            entry != null -> "Confirmed ${entry.packageName} v${entry.versionName ?: "?"} in package catalog."
            pkg == null -> "PackageInstaller completed, but APK package name could not be parsed to verify installation."
            else -> "PackageInstaller completed, but $pkg was not yet visible in package catalog; call verify_state afterwards."
        }
        return PackageOpResult(
            PackageOpAction.Install,
            "PackageInstaller session completed for ${apk.name} (system-confirmed)",
            packageName = pkg,
            installed = entry != null,
            versionName = entry?.versionName,
            versionCode = entry?.versionCode,
            verified = verified,
            note = note,
        )
    }

    private suspend fun uninstallPackage(request: PackageOpRequest): PackageOpResult {
        val pkg = request.packageName!!.trim()
        val entry = catalog.findByPackage(pkg, forceRefresh = true)
            ?: fail(PhoneErrorCode.NOT_FOUND, "Package $pkg is not installed")
        if (entry.isSystem) {
            fail(PhoneErrorCode.PERMISSION_DENIED, "$pkg is a system app and cannot be uninstalled via standard Android flow")
        }
        val intent = Intent(Intent.ACTION_DELETE, Uri.fromParts("package", pkg, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }
            .onFailure { fail(PhoneErrorCode.UNAVAILABLE, "Could not launch system uninstall confirmation") }
        var stillInstalled = true
        if (request.verify) {
            delay(UNINSTALL_CHECK_DELAY_MS)
            stillInstalled = catalog.findByPackage(pkg, forceRefresh = true) != null
        }
        return PackageOpResult(
            PackageOpAction.Uninstall,
            "Opened system uninstall confirmation for $pkg",
            pkg,
            installed = stillInstalled,
            verified = false,
            note = "User must confirm uninstall in Android's dialog; call verify_state afterwards.",
        )
    }

    private suspend fun forceStop(pkg: String): PackageOpResult {
        if (shizuku.state() != ShizukuState.Ready) {
            fail(PhoneErrorCode.PERMISSION_DENIED, "force_stop requires Shizuku to be running and authorized")
        }
        val res = shizuku.run("am force-stop $pkg")
        if (res == null || !res.ok) fail(PhoneErrorCode.UNAVAILABLE, "Shizuku am force-stop failed for $pkg")
        val pid = shizuku.run("pidof $pkg")
        val stopped = pid != null && pid.text.isBlank()
        val note = when {
            pid == null -> "Shizuku could not verify whether $pkg is still running."
            stopped -> "Verified no running process via pidof."
            else -> "$pkg still reports a running PID (${pid.text.trim()})."
        }
        return PackageOpResult(PackageOpAction.ForceStop, "Force-stopped $pkg via Shizuku", pkg, verified = stopped, note = note)
    }

    private fun fail(code: PhoneErrorCode, message: String): Nothing =
        throw PhoneControlException(PhoneStepOutcome.Error(code, message, ControlLayer.Internal))

    private companion object {
        const val UNINSTALL_CHECK_DELAY_MS = 400L
    }
}
