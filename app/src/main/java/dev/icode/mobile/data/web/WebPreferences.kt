package dev.icode.mobile.data.web

import android.content.Context
import dev.icode.mobile.domain.AppLinks
import dev.icode.mobile.domain.DeviceInfoConsent
import dev.icode.mobile.domain.ReportDraft
import java.util.UUID
import org.json.JSONObject

/** iCode's own record of the website: the consent answer, the install ID, and the last config read. */
internal class WebPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("icode_web", Context.MODE_PRIVATE)

    var consent: DeviceInfoConsent
        get() = runCatching { DeviceInfoConsent.valueOf(prefs.getString(KEY_CONSENT, null)!!) }.getOrDefault(DeviceInfoConsent.Unanswered)
        set(value) = prefs.edit().putString(KEY_CONSENT, value.name).apply()

    /** A random ID made on opt-in, never derived from the device; null while not sharing. */
    val installId: String? get() = prefs.getString(KEY_INSTALL_ID, null)

    fun newInstallId(): String = UUID.randomUUID().toString().also { prefs.edit().putString(KEY_INSTALL_ID, it).apply() }

    fun clearInstallId() = prefs.edit().remove(KEY_INSTALL_ID).remove(KEY_REGISTERED).apply()

    /** The facts last registered, so a change (an update, a new runtime) registers again. */
    var registeredFingerprint: String?
        get() = prefs.getString(KEY_REGISTERED, null)
        set(value) = prefs.edit().putString(KEY_REGISTERED, value).apply()

    /** The server's switch and interval, kept from the last config read. */
    var telemetryEnabled: Boolean
        get() = prefs.getBoolean(KEY_TELEMETRY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_TELEMETRY_ENABLED, value).apply()

    var heartbeatMinutes: Long
        get() = prefs.getLong(KEY_HEARTBEAT, DEFAULT_HEARTBEAT_MINUTES)
        set(value) = prefs.edit().putLong(KEY_HEARTBEAT, value).apply()

    /** The last config's links, so About shows them offline. */
    var cachedLinks: AppLinks?
        get() = prefs.getString(KEY_LINKS, null)?.let { runCatching { WebJson.links(JSONObject(it)) }.getOrNull() }
        set(value) = prefs.edit().putString(KEY_LINKS, value?.let { WebJson.linksJson(it).toString() }).apply()

    var cachedSupportText: String
        get() = prefs.getString(KEY_SUPPORT, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_SUPPORT, value).apply()

    /** How often iCode checks for updates by itself, from the last config read. */
    var checkIntervalHours: Long
        get() = prefs.getLong(KEY_CHECK_INTERVAL, DEFAULT_CHECK_INTERVAL_HOURS)
        set(value) = prefs.edit().putLong(KEY_CHECK_INTERVAL, value).apply()

    var lastUpdateCheckAt: Long
        get() = prefs.getLong(KEY_LAST_CHECK, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_CHECK, value).apply()

    /** When notices and the runtime manifest were last asked for: a foreground refresh waits [REFRESH_MILLIS]. */
    var lastRefreshAt: Long
        get() = prefs.getLong(KEY_LAST_REFRESH, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_REFRESH, value).apply()

    /** Optional update version dismissed by the user from standing ambient surfaces. */
    var dismissedUpdateVersion: String?
        get() = prefs.getString(KEY_DISMISSED_UPDATE, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().putString(KEY_DISMISSED_UPDATE, value).apply()

    /** Optional update version whose centered auto-notify prompt was already acknowledged. */
    var promptedUpdateVersion: String?
        get() = prefs.getString(KEY_PROMPTED_UPDATE, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().putString(KEY_PROMPTED_UPDATE, value).apply()

    /** Release version already announced via background Android shade notification. */
    var notifiedUpdateVersion: String?
        get() = prefs.getString(KEY_NOTIFIED_UPDATE, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().putString(KEY_NOTIFIED_UPDATE, value).apply()

    /** The Report a Bug draft, kept until sent so an offline or failed send loses nothing. */
    var reportDraft: ReportDraft
        get() = prefs.getString(KEY_REPORT_DRAFT, null)?.let { runCatching { WebJson.draft(JSONObject(it)) }.getOrNull() } ?: ReportDraft()
        set(value) = prefs.edit().putString(KEY_REPORT_DRAFT, WebJson.draftJson(value).toString()).apply()

    companion object {
        private const val KEY_REPORT_DRAFT = "report_draft"
        const val DEFAULT_CHECK_INTERVAL_HOURS = 24L
        private const val KEY_CHECK_INTERVAL = "check_interval_hours"
        private const val KEY_LAST_CHECK = "last_update_check_at"
        private const val KEY_LAST_REFRESH = "last_refresh_at"
        /** Notices and the manifest are asked for again on coming to the foreground, at most this often. */
        const val REFRESH_MILLIS = 15 * 60_000L
        /** WorkManager's floor for periodic work. */
        const val DEFAULT_HEARTBEAT_MINUTES = 15L
        private const val KEY_CONSENT = "device_info_consent"
        private const val KEY_INSTALL_ID = "install_id"
        private const val KEY_REGISTERED = "registered_fingerprint"
        private const val KEY_TELEMETRY_ENABLED = "telemetry_enabled"
        private const val KEY_HEARTBEAT = "heartbeat_minutes"
        private const val KEY_LINKS = "links"
        private const val KEY_SUPPORT = "support_text"
        private const val KEY_DISMISSED_UPDATE = "dismissed_update_version"
        private const val KEY_PROMPTED_UPDATE = "prompted_update_version"
        private const val KEY_NOTIFIED_UPDATE = "notified_update_version"
    }
}
