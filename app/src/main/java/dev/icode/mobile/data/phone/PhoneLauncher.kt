package dev.icode.mobile.data.phone

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import dev.icode.mobile.domain.phone.PhoneException
import dev.icode.mobile.domain.phone.PhonePlaces
import java.util.concurrent.ConcurrentHashMap

/**
 * Straight there, by intent (docs/voice-and-phone-control.md): an app by its name, a link, a Settings
 * page. Caches launcher queries with bounded TTL and miss-triggered refresh so repeated opens and
 * gate checks avoid scanning PackageManager on every action.
 */
internal class PhoneLauncher(private val context: Context) {
    private val cacheLock = Any()
    @Volatile private var cachedApps: List<PhonePlaces.App>? = null
    @Volatile private var cachedAtMillis: Long = 0L
    private val labels = ConcurrentHashMap<String, String>()
    @Volatile private var homePackages: Set<String>? = null

    /** Clears cached launcher entries and labels after install/remove/change/replace broadcasts. */
    fun invalidate() = synchronized(cacheLock) {
        cachedApps = null
        cachedAtMillis = 0L
        labels.clear()
        homePackages = null
    }

    /** True when [packageName] is a home launcher app (not a target app to reopen via "Show app"). */
    fun isHomePackage(packageName: String): Boolean {
        val known = homePackages ?: runCatching {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            context.packageManager.queryIntentActivities(home, 0)
                .mapTo(HashSet()) { it.activityInfo.packageName }
        }.getOrDefault(emptySet()).also { homePackages = it }
        return packageName in known
    }

    /** The apps the launcher lists, by their names; cached briefly with miss-triggered refresh. */
    fun apps(forceRefresh: Boolean = false): List<PhonePlaces.App> {
        val now = SystemClock.uptimeMillis()
        if (!forceRefresh) {
            val current = cachedApps
            if (current != null && now - cachedAtMillis < CACHE_TTL_MILLIS) return current
        }
        return synchronized(cacheLock) {
            val refreshedNow = SystemClock.uptimeMillis()
            val current = cachedApps
            if (!forceRefresh && current != null && refreshedNow - cachedAtMillis < CACHE_TTL_MILLIS) {
                return@synchronized current
            }
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val manager = context.packageManager
            manager.queryIntentActivities(launcher, 0).map { info ->
                val label = info.loadLabel(manager).toString()
                val pkg = info.activityInfo.packageName
                labels[pkg] = label
                PhonePlaces.App(label, pkg, info.activityInfo.name)
            }.also { list ->
                cachedApps = list
                cachedAtMillis = SystemClock.uptimeMillis()
            }
        }
    }

    /** [packageName]'s name as the user sees it; the package itself when it has none. */
    fun label(packageName: String): String = labels[packageName] ?: runCatching {
        context.packageManager.run { getApplicationLabel(getApplicationInfo(packageName, 0)).toString() }
    }.getOrDefault(packageName).also { labels[packageName] = it }

    fun openApp(name: String): String = openAppWithPackage(name).first

    /** Opens [name] by its launch intent, returning its user-facing status and Android package name. */
    fun openAppWithPackage(name: String): Pair<String, String> {
        val found = PhonePlaces.app(name, apps()).let { first ->
            if (first is PhonePlaces.Found.None) PhonePlaces.app(name, apps(forceRefresh = true)) else first
        }
        return when (found) {
            is PhonePlaces.Found.One -> {
                val app = found.value
                start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(app.packageName, app.activity))
                "Opened ${app.label}" to app.packageName
            }
            is PhonePlaces.Found.Several -> throw PhoneException("Several apps match “$name”: ${found.names.joinToString()}. Name one.")
            PhonePlaces.Found.None -> throw PhoneException("No app called “$name” is installed")
        }
    }

    /** Brings [packageName]'s running task to the foreground (or launches it) without resetting its back stack. */
    fun openPackage(packageName: String): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: if (packageName == SETTINGS_PACKAGE) Intent(Settings.ACTION_SETTINGS) else return false
        return runCatching {
            context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        }.isSuccess
    }

    fun openLink(link: String): String {
        if (!PhonePlaces.linkAllowed(link)) throw PhoneException("Only web, phone, message, mail, map and store links open: not “${link.substringBefore(':')}”")
        start(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
        return "Opened $link"
    }

    fun openSettings(name: String, app: String?): String {
        if (app != null) {
            val found = PhonePlaces.app(app, apps()).let { first ->
                if (first is PhonePlaces.Found.None) PhonePlaces.app(app, apps(forceRefresh = true)) else first
            }
            val target = (found as? PhonePlaces.Found.One)?.value
                ?: throw PhoneException("No single app called “$app” is installed")
            start(Intent(PhonePlaces.APP_INFO, Uri.fromParts("package", target.packageName, null)))
            return "Opened App info of ${target.label}"
        }
        val page = PhonePlaces.settings(name)
            ?: throw PhoneException("No Settings page called “$name”. Pages: ${PhonePlaces.SETTINGS.joinToString { it.name }}")
        start(Intent(page.action))
        return "Opened ${page.name}"
    }

    private fun start(intent: Intent) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        } catch (missing: ActivityNotFoundException) {
            throw PhoneException("Nothing on this phone opens that")
        } catch (refused: SecurityException) {
            throw PhoneException("Android refused to open that")
        }
    }

    private companion object {
        const val CACHE_TTL_MILLIS = 30_000L
        const val SETTINGS_PACKAGE = "com.android.settings"
    }
}
