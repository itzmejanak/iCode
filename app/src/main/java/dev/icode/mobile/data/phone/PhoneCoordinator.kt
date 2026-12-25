package dev.icode.mobile.data.phone

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.content.edit
import dev.icode.mobile.data.notify.NotificationLink
import dev.icode.mobile.data.phone.shizuku.ShizukuShell
import dev.icode.mobile.data.runtime.TerminalSessionManager
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.BackgroundPlace
import dev.icode.mobile.domain.notices.PhoneNotices
import dev.icode.mobile.domain.PhoneBatchCapacity
import dev.icode.mobile.domain.PhoneIntent
import dev.icode.mobile.domain.phone.PhoneAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

/**
 * Phone control (docs/voice-and-phone-control.md): what iCode may do on the phone, read live into
 * the snapshot; Shizuku's permission and its one-tap service; and whether the bubble is out. The
 * assistant's tools reach the phone through [control].
 */
internal class PhoneCoordinator(
    context: Context,
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
    batchCapacity: () -> PhoneBatchCapacity = { PhoneBatchCapacity.Auto },
) {
    private val app = context.applicationContext
    private val shizuku = ShizukuShell(app)
    private val preferences = app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val launcher = PhoneLauncher(app)
    val control: PhoneControl = AndroidPhoneControl(
        launcher = launcher,
        shizuku = shizuku,
        own = app.packageName,
        batchCapacity = batchCapacity,
        onLastAppChanged = { pkg ->
            val label = pkg?.let(launcher::label)
            stateHolder.update { it.copy(phone = it.phone.copy(lastAppLabel = label)) }
        },
    )

    /** iCode's service as Android's list of enabled services names it. */
    private val component = ComponentName(app, PhoneService::class.java).flattenToString()

    /**
     * Read again whenever the service connects or goes, and as Shizuku comes and goes. While it is on,
     * the foreground service runs, started again with the microphone each time iCode is on screen.
     */
    fun start() {
        scope.launch { PhoneService.current.collect { refresh() } }
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener { refresh() }
        val onScreen = TerminalSessionManager.get(app).screenVisible
        val microphone = stateHolder.snapshot.map { it.voice.microphone }
        scope.launch {
            combine(PhoneService.current.map { it != null }, onScreen, microphone) { on, front, allowed -> Triple(on, front, allowed) }
                .distinctUntilChanged()
                .collect { (on, front, _) ->
                    when {
                        !on -> PhoneForegroundService.stop(app)
                        front -> PhoneForegroundService.start(app, microphone = true)
                        // Away, a running service keeps the microphone it holds; one Android stopped comes back without it.
                        !PhoneForegroundService.running -> PhoneForegroundService.start(app, microphone = false)
                    }
                }
        }
    }

    fun handle(intent: PhoneIntent) {
        when (intent) {
            PhoneIntent.Refresh -> refresh()
            PhoneIntent.RequestShizuku -> shizuku.requestPermission { refresh() }
            PhoneIntent.TurnOnWithShizuku -> scope.launch(Dispatchers.IO) {
                if (!shizuku.turnOnService(component)) stateHolder.tell(PhoneNotices.shizukuRefused())
                refresh()
            }
            PhoneIntent.TurnOff -> PhoneService.current.value?.disableSelf()
            PhoneIntent.OpenAccessibility -> openAccessibility()
            is PhoneIntent.ShowBubble -> {
                preferences.edit { putBoolean(BUBBLE, intent.shown) }
                refresh()
            }
            PhoneIntent.ShowLastApp -> showLastApp()
        }
    }

    private fun showLastApp() {
        val pkg = control.lastApp
        if (pkg == null) {
            runCatching { app.startActivity(NotificationLink.intent(app, NotificationLink.Work(BackgroundPlace.Assistant))) }
            return
        }
        val front = PhoneService.current.value?.rootInActiveWindow?.packageName?.toString()
        if (front == pkg) return
        if (!control.openPackage(pkg)) {
            scope.launch { stateHolder.tell(PhoneNotices.appNotOpened(control.label(pkg))) }
        }
    }

    private fun refresh() = scope.launch(Dispatchers.IO) {
        val service = PhoneService.current.value != null
        val access = PhoneAccess(
            service = service,
            shizuku = shizuku.state(),
            bubble = service && preferences.getBoolean(BUBBLE, true),
            systemButton = onSystemButton(),
            lastAppLabel = control.lastApp?.let(control::label),
        )
        stateHolder.update { it.copy(phone = access) }
    }

    private fun openAccessibility() {
        val pages = listOf(
            Intent(ACCESSIBILITY_DETAILS).putExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName(app, PhoneService::class.java)),
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
        )
        pages.firstOrNull { page ->
            runCatching { app.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        }
    }

    /** Android's accessibility button lists iCode's service: Settings.Secure's key, readable by apps (`@Readable`). */
    private fun onSystemButton(): Boolean = runCatching {
        val short = ComponentName(app, PhoneService::class.java).flattenToShortString()
        Settings.Secure.getString(app.contentResolver, BUTTON_TARGETS).orEmpty().split(':').any { it == component || it == short }
    }.getOrDefault(false)

    private companion object {
        const val PREFERENCES = "phone"
        const val BUBBLE = "bubble"
        const val BUTTON_TARGETS = "accessibility_button_targets"

        /** Settings' page of one service (`Settings.ACTION_ACCESSIBILITY_DETAILS_SETTINGS`, a system constant); it opens an app's own service. */
        const val ACCESSIBILITY_DETAILS = "android.settings.ACCESSIBILITY_DETAILS_SETTINGS"
    }
}
