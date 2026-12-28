package dev.icode.mobile.data.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.domain.phone.PackageCatalogQuery
import dev.icode.mobile.domain.phone.PackageCatalogResult
import dev.icode.mobile.domain.phone.PackageEntry
import dev.icode.mobile.domain.phone.PackageVisibilitySource
import dev.icode.mobile.domain.phone.PhonePackageQueryRules
import dev.icode.mobile.domain.phone.ShizukuState
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Authoritative Android package catalog (#84): PackageManager-only by default (no
 * `QUERY_ALL_PACKAGES`), optional Shizuku `pm list packages` augmentation when authorized and
 * requested, duplicate-safe canonical IDs, and broadcast-driven cache invalidation.
 */
internal class PhonePackageCatalog(
    context: Context,
    private val launcher: PhoneLauncher,
    private val shizuku: ShizukuShell,
) {
    private val app = context.applicationContext
    private val pm: PackageManager = app.packageManager
    private val lock = Any()
    private val registered = AtomicBoolean(false)
    private val version = AtomicLong(0L)
    @Volatile private var cached: List<PackageEntry>? = null
    @Volatile private var cachedAtMillis: Long = 0L
    @Volatile private var cachedSource: PackageVisibilitySource = PackageVisibilitySource.PackageManagerQueries

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action in PACKAGE_ACTIONS) invalidate()
        }
    }

    /** Subscribes to install/remove/change/replace broadcasts to invalidate stale entries immediately. */
    fun registerReceiver() {
        if (!registered.compareAndSet(false, true)) return
        val filter = IntentFilter().apply {
            PACKAGE_ACTIONS.forEach(::addAction)
            addDataScheme("package")
        }
        runCatching {
            ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        }.onFailure {
            registered.set(false)
        }
    }

    /** Detaches the package broadcast receiver when tearing down. */
    fun unregisterReceiver() {
        if (!registered.compareAndSet(true, false)) return
        runCatching { app.unregisterReceiver(receiver) }
    }

    /** Clears both catalog and launcher caches and bumps [cacheVersion]. */
    fun invalidate() {
        synchronized(lock) {
            cached = null
            cachedAtMillis = 0L
            cachedSource = PackageVisibilitySource.PackageManagerQueries
            version.incrementAndGet()
        }
        launcher.invalidate()
    }

    fun cacheVersion(): Long = version.get()

    suspend fun query(request: PackageCatalogQuery): PackageCatalogResult = withContext(Dispatchers.IO) {
        val exactPkg = request.packageName?.trim()?.takeIf { it.isNotEmpty() }
        val (entries, source) = snapshot(
            useShizuku = request.useShizuku,
            forceRefresh = request.forceRefresh,
        )
        val merged = if (exactPkg != null && entries.none { it.packageName == exactPkg }) {
            directPackageEntry(exactPkg, launcherActivities())?.let { entries + it } ?: entries
        } else {
            entries
        }
        PhonePackageQueryRules.filterAndRank(merged, request, source, version.get())
    }

    suspend fun findByPackage(packageName: String, forceRefresh: Boolean = false): PackageEntry? {
        val trimmed = packageName.trim()
        if (trimmed.isEmpty()) return null
        return query(
            PackageCatalogQuery(
                packageName = trimmed,
                includeNonLauncher = true,
                includeSystem = true,
                forceRefresh = forceRefresh,
                limit = 1,
            ),
        ).entries.firstOrNull()
    }

    suspend fun findByLabel(label: String, forceRefresh: Boolean = false): List<PackageEntry> {
        val target = label.trim()
        if (target.isEmpty()) return emptyList()
        return query(
            PackageCatalogQuery(
                query = target,
                includeNonLauncher = false,
                includeSystem = true,
                forceRefresh = forceRefresh,
                limit = PackageCatalogQuery.MAX_LIMIT,
            ),
        ).entries.filter { it.label.equals(target, ignoreCase = true) }
    }

    private suspend fun snapshot(
        useShizuku: Boolean,
        forceRefresh: Boolean,
    ): Pair<List<PackageEntry>, PackageVisibilitySource> {
        val canUseShizuku = useShizuku && shizuku.state() == ShizukuState.Ready
        val now = SystemClock.uptimeMillis()
        if (!forceRefresh) {
            synchronized(lock) {
                val existing = cached
                val fresh = existing != null && now - cachedAtMillis < CACHE_TTL_MILLIS
                val sourceOk = !canUseShizuku || cachedSource == PackageVisibilitySource.PackageManagerWithShizuku
                if (fresh && sourceOk) return existing to cachedSource
            }
        }

        val shizukuPackages = if (canUseShizuku) {
            shizuku.run("pm list packages")
                ?.takeIf { it.ok }
                ?.text
                ?.let(PhonePackageQueryRules::parsePmListPackages)
                ?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
        val source = if (shizukuPackages != null) {
            PackageVisibilitySource.PackageManagerWithShizuku
        } else {
            PackageVisibilitySource.PackageManagerQueries
        }

        val launchers = launcherActivities(forceRefresh)
        val byPackage = LinkedHashMap<String, PackageEntry>()
        runCatching { pm.getInstalledPackages(0) }.getOrDefault(emptyList()).forEach { info ->
            val pkg = info.packageName
            if (pkg.isBlank()) return@forEach
            byPackage[pkg] = toEntry(info, launchers[pkg])
        }
        launchers.forEach { (pkg, activity) ->
            if (pkg !in byPackage) {
                byPackage[pkg] = directPackageEntry(pkg, launchers)
                    ?: PackageEntry(packageName = pkg, label = launcher.label(pkg), launcherActivity = activity)
            }
        }
        shizukuPackages?.forEach { pkg ->
            if (pkg !in byPackage) {
                byPackage[pkg] = directPackageEntry(pkg, launchers)
                    ?: PackageEntry(packageName = pkg, label = pkg, enabled = true, launcherActivity = launchers[pkg])
            }
        }

        val list = byPackage.values.toList()
        synchronized(lock) {
            cached = list
            cachedAtMillis = SystemClock.uptimeMillis()
            cachedSource = source
            version.incrementAndGet()
        }
        return list to source
    }

    private fun launcherActivities(forceRefresh: Boolean = false): Map<String, String> =
        launcher.apps(forceRefresh).associate { it.packageName to it.activity }

    private fun directPackageEntry(pkg: String, launchers: Map<String, String>): PackageEntry? =
        runCatching { pm.getPackageInfo(pkg, 0) }.getOrNull()?.let { toEntry(it, launchers[pkg]) }

    private fun toEntry(info: PackageInfo, launcherActivity: String?): PackageEntry {
        val pkg = info.packageName
        val appInfo = info.applicationInfo
        val label = appInfo?.let { runCatching { it.loadLabel(pm).toString() }.getOrNull() }
            ?.takeIf { it.isNotBlank() } ?: pkg
        val installer = runCatching { pm.getInstallSourceInfo(pkg).installingPackageName }.getOrNull()
        val isSystem = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        return PackageEntry(
            packageName = pkg,
            label = label,
            versionName = info.versionName,
            versionCode = info.longVersionCode,
            enabled = appInfo?.enabled ?: true,
            launcherActivity = launcherActivity,
            installerPackage = installer,
            isSystem = isSystem,
        )
    }

    private companion object {
        const val CACHE_TTL_MILLIS = 30_000L
        val PACKAGE_ACTIONS = setOf(
            Intent.ACTION_PACKAGE_ADDED,
            Intent.ACTION_PACKAGE_REMOVED,
            Intent.ACTION_PACKAGE_CHANGED,
            Intent.ACTION_PACKAGE_REPLACED,
        )
    }
}
