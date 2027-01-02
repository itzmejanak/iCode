package dev.icode.mobile.data.web

import android.content.Context
import dev.icode.mobile.data.notices.NoticeStore
import dev.icode.mobile.data.runtime.ManifestSource
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.DeviceInfoConsent
import dev.icode.mobile.domain.ICodeEffect
import dev.icode.mobile.domain.ReportDraft
import dev.icode.mobile.domain.ReportSending
import dev.icode.mobile.domain.ReportState
import dev.icode.mobile.domain.UpdateCheck
import dev.icode.mobile.domain.WebIntent
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Website coordination: Settings › Application, real-time update/notice/manifest checks, and reports. */
internal class WebCoordinator(
    private val context: Context,
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
) {
    private val prefs = WebPreferences(context)
    private val client = ICodeWebClient()
    private val reporter = DeviceInfoReporter(context.applicationContext, prefs, client)
    private val reports = ReportSender(context.applicationContext, client)
    private val updateDownloader = AppUpdateDownloader(context.applicationContext, stateHolder, scope)
    private val notices = NoticeStore.get(context)
    private val sendingReport = AtomicBoolean(false)
    private val checkingUpdate = AtomicBoolean(false)
    private val liveSync = WebLiveSync(scope, ::syncRealtime)
    @Volatile private var configEtag: String? = null
    @Volatile private var releaseEtag: String? = null

    /** Publishes what is known offline, starts live foreground sync, and schedules background workers. */
    fun start() {
        stateHolder.update {
            it.copy(
                web = it.web.copy(
                    consent = prefs.consent,
                    links = prefs.cachedLinks,
                    supportText = prefs.cachedSupportText,
                    dismissedUpdateVersion = prefs.dismissedUpdateVersion,
                    report = ReportState(draft = prefs.reportDraft),
                    manifest = ManifestSource.origin(context.applicationContext),
                ),
            )
        }
        liveSync.observeConnectivity(context.applicationContext)
        liveSync.triggerStartup()
        scope.launch(Dispatchers.IO) {
            reporter.schedule()
            BackgroundUpdateScheduler.schedule(context.applicationContext, client)
        }
    }

    /** Tracks foreground visibility for real-time ticks, resume catch-up, and heartbeats. */
    fun onScreenVisible(visible: Boolean) {
        if (visible) scope.launch(Dispatchers.IO) { reporter.report() }
        liveSync.onScreenVisible(visible)
    }

    fun onForeground() = onScreenVisible(true)

    fun handle(intent: WebIntent) {
        when (intent) {
            WebIntent.RefreshAppConfig -> scope.launch(Dispatchers.IO) { refreshConfig(force = true); refreshFromWebsite() }
            WebIntent.CheckForUpdates -> scope.launch(Dispatchers.IO) { checkForUpdates(manual = true) }
            is WebIntent.SetDeviceInfoConsent -> scope.launch(Dispatchers.IO) { setConsent(intent.shared) }
            WebIntent.OpenReport -> scope.launch(Dispatchers.IO) { refreshReportPolicy() }
            is WebIntent.EditReport -> {
                prefs.reportDraft = intent.draft
                updateReport { it.copy(draft = intent.draft, sending = if (it.sending is ReportSending.Sending) it.sending else ReportSending.Idle) }
            }
            WebIntent.SendReport -> scope.launch(Dispatchers.IO) { sendReport() }
            WebIntent.NewReport -> {
                prefs.reportDraft = ReportDraft()
                updateReport { it.copy(draft = ReportDraft(), sending = ReportSending.Idle) }
            }
            WebIntent.DownloadUpdate -> {
                BackgroundUpdateScheduler.clearNotification(context)
                updateDownloader.start()
            }
            WebIntent.CancelUpdateDownload -> updateDownloader.cancel()
            WebIntent.InstallDownloadedUpdate -> {
                BackgroundUpdateScheduler.clearNotification(context)
                updateDownloader.install()
            }
            is WebIntent.DismissUpdate -> {
                BackgroundUpdateScheduler.clearNotification(context)
                prefs.dismissedUpdateVersion = intent.versionName
                stateHolder.update { it.copy(web = it.web.copy(dismissedUpdateVersion = intent.versionName)) }
            }
            WebIntent.DismissUpdateFailure -> stateHolder.update { state ->
                state.copy(web = state.web.copy(update = dismissUpdateFailure(state.web.update)))
            }
        }
    }

    private suspend fun syncRealtime(): Boolean = withContext(Dispatchers.IO) {
        if (!client.configured) return@withContext true
        val configOk = refreshConfig(force = false)
        val siteOk = refreshFromWebsite()
        val updateOk = checkForUpdates(manual = false)
        configOk && siteOk && updateOk
    }

    private fun updateReport(change: (ReportState) -> ReportState) =
        stateHolder.update { it.copy(web = it.web.copy(report = change(it.web.report))) }

    private fun refreshReportPolicy() {
        if (!client.configured) return
        runCatching { client.reportPolicy() }.onSuccess { policy -> updateReport { it.copy(policy = policy) } }
    }

    private fun sendReport() {
        if (!sendingReport.compareAndSet(false, true)) return
        try {
            val state = stateHolder.current.web.report
            val failed = { reason: String -> updateReport { it.copy(sending = ReportSending.Failed(reason)) } }
            if (!client.configured) return failed("Reports are not available in this build")
            updateReport { it.copy(sending = ReportSending.Sending("Connecting…")) }
            val policy = state.policy ?: runCatching { client.reportPolicy() }.getOrNull()
                ?: return failed("Couldn't reach the iCode website — your report is saved, try again")
            if (!policy.enabled) return failed("Reports are closed right now")
            runCatching {
                reports.send(state.draft, policy) { step -> updateReport { it.copy(sending = ReportSending.Sending(step)) } }
            }.fold(
                onSuccess = { number ->
                    prefs.reportDraft = ReportDraft()
                    updateReport { it.copy(draft = ReportDraft(), policy = policy, sending = ReportSending.Sent(number)) }
                },
                onFailure = { e ->
                    if (e is CancellationException) throw e
                    failed((e as? ICodeWebClient.WebException)?.message ?: "Couldn't send — your report is saved, try again")
                },
            )
        } finally {
            sendingReport.set(false)
        }
    }

    private fun refreshConfig(force: Boolean): Boolean {
        if (!client.configured) return true
        return runCatching { client.appConfigIfModified(if (force) null else configEtag) }.fold(
            onSuccess = { fetched ->
                if (fetched != null) {
                    val (config, etag) = fetched
                    configEtag = etag
                    prefs.cachedLinks = config.links
                    prefs.cachedSupportText = config.supportText
                    prefs.telemetryEnabled = config.telemetryEnabled
                    prefs.heartbeatMinutes = config.heartbeatMinutes
                    prefs.checkIntervalHours = config.checkIntervalHours
                    stateHolder.update { it.copy(web = it.web.copy(links = config.links, supportText = config.supportText)) }
                }
                true
            },
            onFailure = { e ->
                if (e is CancellationException) throw e
                false
            },
        )
    }

    private suspend fun refreshFromWebsite(): Boolean {
        if (!client.configured) return true
        prefs.lastRefreshAt = System.currentTimeMillis()
        val noticesOk = refreshNotices()
        val origin = ManifestSource.refresh(context.applicationContext, client)
        stateHolder.update { it.copy(web = it.web.copy(manifest = origin)) }
        return noticesOk
    }

    private suspend fun refreshNotices(): Boolean {
        val fresh = runCatching { client.notices() }.fold(
            onSuccess = { it.filterNot { n -> notices.knows(n.id) } },
            onFailure = { e ->
                if (e is CancellationException) throw e
                return false
            },
        )
        fresh.sortedBy { it.at }.forEach { notice ->
            notices.add(notice)
            stateHolder.emit(ICodeEffect.Told(notice))
        }
        return true
    }

    private fun checkForUpdates(manual: Boolean): Boolean {
        if (!client.updates) {
            if (manual) stateHolder.update { it.copy(web = it.web.copy(update = UpdateCheck.Failed("Updates are not available in this build"))) }
            return true
        }
        val current = stateHolder.current.web.update
        if (!manual && current is UpdateCheck.Downloading) return true
        if (!checkingUpdate.compareAndSet(false, true)) return true
        try {
            if (manual || current is UpdateCheck.Idle || current is UpdateCheck.Failed) {
                stateHolder.update { it.copy(web = it.web.copy(update = UpdateCheck.Checking)) }
            }
            val fetched = runCatching { client.latestReleaseIfModified(if (manual) null else releaseEtag) }.fold(
                onSuccess = { it },
                onFailure = { e ->
                    if (e is CancellationException) throw e
                    if (manual || current is UpdateCheck.Idle) {
                        stateHolder.update { it.copy(web = it.web.copy(update = UpdateCheck.Failed("Couldn't reach the iCode website"))) }
                    }
                    return false
                },
            )
            prefs.lastUpdateCheckAt = System.currentTimeMillis()
            if (fetched == null) return true
            val (latest, etag) = fetched
            releaseEtag = etag
            val release = latest.release
            val next = if (release == null || !latest.updateAvailable) {
                BackgroundUpdateScheduler.clearNotification(context)
                if (current is UpdateCheck.ReadyToInstall && !manual) current else UpdateCheck.UpToDate
            } else if (current is UpdateCheck.ReadyToInstall && current.versionName == release.versionName) {
                current
            } else {
                prefs.notifiedUpdateVersion = release.versionName
                UpdateCheck.Available(release.versionName, release.downloadUrl, release.sha256, latest.updateRequired)
            }
            stateHolder.update { it.copy(web = it.web.copy(update = next)) }
            return true
        } finally {
            checkingUpdate.set(false)
        }
    }

    private fun setConsent(shared: Boolean) {
        val previous = prefs.consent
        prefs.consent = if (shared) DeviceInfoConsent.Shared else DeviceInfoConsent.NotShared
        stateHolder.update { it.copy(web = it.web.copy(consent = prefs.consent)) }
        if (shared) reporter.report() else if (previous == DeviceInfoConsent.Shared) reporter.forget()
        reporter.schedule()
    }

    internal companion object {
        fun dismissUpdateFailure(update: UpdateCheck): UpdateCheck =
            (update as? UpdateCheck.Failed)?.let { it.offer ?: UpdateCheck.Idle } ?: update
    }
}
