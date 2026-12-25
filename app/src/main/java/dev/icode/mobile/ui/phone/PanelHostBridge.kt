package dev.icode.mobile.ui.phone

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import dev.icode.mobile.data.notify.NotificationLink
import dev.icode.mobile.data.phone.PhoneCapture
import dev.icode.mobile.data.phone.PhoneService
import dev.icode.mobile.domain.BackgroundPlace
import dev.icode.mobile.domain.GitChange
import dev.icode.mobile.domain.ICodeEffect
import dev.icode.mobile.domain.ICodeGateway
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.NoticeIntent
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.notices.PhoneNotices
import dev.icode.mobile.domain.phone.FloatingPanelSavedState
import dev.icode.mobile.ui.SharedFiles
import dev.icode.mobile.ui.copyText
import dev.icode.mobile.ui.screens.tools.AssistantPickers
import dev.icode.mobile.ui.screens.tools.DraftFile
import dev.icode.mobile.ui.screens.tools.attachedWith
import dev.icode.mobile.ui.screens.tools.describe
import dev.icode.mobile.ui.screens.tools.pictureFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Handles overlay file picking, screen capture, deep links into iCode, and durable draft
 * persistence for [PanelControl].
 */
internal class PanelHostBridge(
    private val service: PhoneService,
    private val gateway: ICodeGateway,
    private val presence: PhonePresence,
    private val scope: CoroutineScope,
    private val show: () -> Unit,
    private val close: () -> Unit,
    private val open: () -> Unit,
) {
    private val prefs = service.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)

    val pickers = AssistantPickers(
        photos = { pick(PhonePickActivity.Pick.Photos) },
        files = { pick(PhonePickActivity.Pick.Files) },
        camera = { pick(PhonePickActivity.Pick.Camera) }.takeIf { service.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) },
        screen = ::captureScreen,
    )

    fun restoreState() {
        presence.restore(FloatingPanelSavedState.decode(prefs.getString(KEY_SAVED, null)))
    }

    fun persistState() {
        prefs.edit().putString(KEY_SAVED, presence.savedState().encode()).apply()
    }

    fun openIn(place: BackgroundPlace) = startMainActivity(NotificationLink.intent(service, NotificationLink.Work(place)))

    fun openFileInEditor(location: String) {
        gateway.dispatch(ICodeIntent.OpenFile(location))
        openIn(BackgroundPlace.Editor)
    }

    fun openDiffInICode(change: GitChange) {
        gateway.dispatch(ICodeIntent.OpenDiff(change.path, change.staged))
        openIn(BackgroundPlace.DiffView)
    }

    fun openTerminalSession(sessionId: String) = startMainActivity(NotificationLink.intent(service, NotificationLink.Session(sessionId)))

    /**
     * Launches iCode's [MainActivity] BEFORE closing the overlay window so the still-visible
     * overlay preserves Android 14+ background-activity-launch eligibility across OEMs.
     */
    private fun startMainActivity(intent: Intent) {
        val launched = runCatching { service.startActivity(intent) }.isSuccess
        if (!launched) {
            runCatching {
                PendingIntent.getActivity(
                    service,
                    0,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ).send()
            }
        }
        close()
    }

    /** Queued bubble voice action waiting on [SystemPermission.Microphone]. */
    private var pendingMicTalk = false
    private var pendingMicListen: Boolean? = null

    fun clearPendingMic() { pendingMicTalk = false; pendingMicListen = null }

    fun queueMicListen(interrupt: Boolean) {
        pendingMicTalk = false
        pendingMicListen = interrupt
        gateway.dispatch(ICodeIntent.RequestSystemPermission(SystemPermission.Microphone))
    }

    fun queueMicTalk() {
        pendingMicTalk = true
        pendingMicListen = null
        gateway.dispatch(ICodeIntent.RequestSystemPermission(SystemPermission.Microphone))
    }

    fun handleBackgroundEffect(
        effect: ICodeEffect,
        startListen: (Boolean) -> Unit,
        startTalk: () -> Unit,
    ) {
        when (effect) {
            is ICodeEffect.ShareChat -> shareChat(effect.title, effect.text)
            is ICodeEffect.RequestSystemPermission -> requestSystemPermission(effect.permission, settingsOnly = false) { granted ->
                onPermissionFinished(effect.permission, granted, startListen, startTalk)
            }
            is ICodeEffect.OpenSystemSettings -> requestSystemPermission(effect.permission, settingsOnly = true) { granted ->
                onPermissionFinished(effect.permission, granted, startListen, startTalk)
            }
            else -> Unit
        }
    }

    private fun onPermissionFinished(
        permission: SystemPermission,
        granted: Boolean,
        startListen: (Boolean) -> Unit,
        startTalk: () -> Unit,
    ) {
        if (permission != SystemPermission.Microphone) {
            if (granted && presence.permissionPrompt == permission) presence.permissionPrompt = null
            return
        }
        if (!granted) {
            presence.talk = false
            presence.permissionPrompt = SystemPermission.Microphone
            if (!presence.open) open()
            return
        }
        val talk = pendingMicTalk
        val listenInterrupt = pendingMicListen
        clearPendingMic()
        presence.permissionPrompt = null
        when {
            talk -> startTalk()
            listenInterrupt != null -> startListen(listenInterrupt)
        }
    }

    private fun shareChat(title: String, text: String) {
        close()
        val shared = runCatching { SharedFiles.shareText(service, title, text) }.isSuccess
        if (!shared) copyText(service, title, text, "Transcript copied", gateway::dispatch)
    }

    /** Launches Android's permission prompt/page via [PhonePermissionActivity] over the current app (#73). */
    private fun requestSystemPermission(permission: SystemPermission, settingsOnly: Boolean, onResolved: (Boolean) -> Unit) {
        val wasOpen = presence.open
        presence.addOpen = false
        presence.picking = true
        show()
        PhonePermissionActivity.start(service, permission, settingsOnly) { granted ->
            presence.picking = false
            onResolved(granted)
            if (wasOpen && !presence.open && !presence.talk && !presence.handsOff) open() else show()
        }
    }

    private fun pick(pick: PhonePickActivity.Pick) {
        presence.addOpen = false
        presence.picking = true
        show()
        PhonePickActivity.start(service, pick, ::attach)
    }

    private fun captureScreen() {
        presence.addOpen = false
        presence.picking = true
        show()
        scope.launch {
            delay(GIVE_WAY_MILLIS)
            val file = PhoneCapture.shot(service)?.let { shot ->
                withContext(Dispatchers.IO) {
                    runCatching {
                        val (picture, uri) = pictureFile(service, SCREEN)
                        picture.writeBytes(shot.jpeg)
                        describe(service, uri)
                    }.getOrNull()
                }
            }
            if (file == null) gateway.dispatch(NoticeIntent.Tell(PhoneNotices.noScreen()))
            attach(listOfNotNull(file))
        }
    }

    private fun attach(files: List<DraftFile>) {
        presence.attached = attachedWith(presence.attached, files, gateway::dispatch)
        persistState()
        open()
    }

    private companion object {
        const val GIVE_WAY_MILLIS = 250L
        const val SCREEN = "screen"
        const val STATE_PREFS = "phone_panel_state"
        const val KEY_SAVED = "saved"
    }
}
