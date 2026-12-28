package dev.icode.mobile.data.web

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.data.notices.NoticeNotifications
import dev.icode.mobile.data.notices.NoticeStore
import dev.icode.mobile.data.notify.IcodeChannel
import dev.icode.mobile.data.notify.IcodeNotifications
import dev.icode.mobile.data.notify.NotificationKey
import dev.icode.mobile.data.notify.NotificationLink
import dev.icode.mobile.data.runtime.ManifestSource
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Schedules periodic background checks (15 min WorkManager floor) for new iCode releases,
 * website notices, and runtime manifest updates while the app is closed.
 */
internal object BackgroundUpdateScheduler {
    private const val WORK_NAME = "icode-background-update-check"
    private const val INTERVAL_MINUTES = 15L

    fun schedule(context: Context, client: ICodeWebClient = ICodeWebClient()) {
        runCatching {
            val work = WorkManager.getInstance(context.applicationContext)
            if (!client.configured) {
                work.cancelUniqueWork(WORK_NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<BackgroundUpdateWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            work.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }.onFailure { BackendLog.d("web", "Background update scheduling skipped: ${it.message}") }
    }

    fun clearNotification(context: Context) {
        runCatching { IcodeNotifications(context.applicationContext).cancel(NotificationKey.AppUpdate) }
    }

    /** Pure deduplication rule for posting a background release notification in Android's shade. */
    fun shouldNotifyRelease(
        versionName: String,
        required: Boolean,
        notifiedVersion: String?,
        dismissedVersion: String?,
        promptedVersion: String?,
        foreground: Boolean,
    ): Boolean {
        if (foreground || notifiedVersion == versionName) return false
        return required || (dismissedVersion != versionName && promptedVersion != versionName)
    }
}

/** Background WorkManager entry point for releases, notices, and runtime manifest refresh. */
internal class BackgroundUpdateWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val client = ICodeWebClient()
        if (!client.configured) return@withContext Result.success()
        val prefs = WebPreferences(applicationContext)
        try {
            ManifestSource.refresh(applicationContext, client)
            refreshNotices(client)
            if (client.updates) checkRelease(client, prefs)
        } catch (e: CancellationException) {
            throw e
        } catch (error: Throwable) {
            BackendLog.d("web", "Background update check skipped: ${error.message}")
        }
        Result.success()
    }

    private fun refreshNotices(client: ICodeWebClient) {
        val store = NoticeStore.get(applicationContext)
        val fresh = runCatching { client.notices() }.getOrNull()?.filterNot { store.knows(it.id) }.orEmpty()
        if (fresh.isEmpty()) return
        fresh.sortedBy { it.at }.forEach(store::add)
        if (!WebLiveSync.isAppForeground) {
            runCatching {
                NoticeNotifications(applicationContext, IcodeNotifications(applicationContext))
                    .show(store.notices.value, screenVisible = false)
            }
        }
    }

    private fun checkRelease(client: ICodeWebClient, prefs: WebPreferences) {
        val latest = runCatching { client.latestRelease() }.getOrNull() ?: return
        prefs.lastUpdateCheckAt = System.currentTimeMillis()
        val release = latest.release
        if (release == null || !latest.updateAvailable) {
            BackgroundUpdateScheduler.clearNotification(applicationContext)
            return
        }
        val shouldNotify = BackgroundUpdateScheduler.shouldNotifyRelease(
            versionName = release.versionName,
            required = latest.updateRequired,
            notifiedVersion = prefs.notifiedUpdateVersion,
            dismissedVersion = prefs.dismissedUpdateVersion,
            promptedVersion = prefs.promptedUpdateVersion,
            foreground = WebLiveSync.isAppForeground,
        )
        if (!shouldNotify) return
        val shade = IcodeNotifications(applicationContext)
        val title = if (latest.updateRequired) "Update required: iCode ${release.versionName}" else "iCode ${release.versionName} available"
        val notification = shade.builder(IcodeChannel.AppUpdates)
            .setContentTitle(title)
            .setContentText("Tap to open iCode and update.")
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(shade.open(NotificationLink.App))
            .build()
        runCatching { shade.post(NotificationKey.AppUpdate, notification) }
        prefs.notifiedUpdateVersion = release.versionName
    }
}
