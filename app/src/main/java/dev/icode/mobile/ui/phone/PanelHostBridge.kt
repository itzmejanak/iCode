package dev.icode.mobile.ui.phone

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import dev.icode.mobile.data.notify.NotificationLink
import dev.icode.mobile.data.phone.PhoneCapture
import dev.icode.mobile.data.phone.PhoneService
import dev.icode.mobile.domain.Asked
import dev.icode.mobile.domain.BackgroundPlace
import dev.icode.mobile.domain.GitChange
import dev.icode.mobile.domain.ICodeGateway
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.NoticeIntent
import dev.icode.mobile.domain.PhoneIntent
import dev.icode.mobile.domain.SystemPermission
import dev.icode.mobile.domain.notices.PhoneNotices
import dev.icode.mobile.domain.phone.FloatingPanelSavedState
import dev.icode.mobile.domain.phone.PhoneAccess
import dev.icode.mobile.domain.phone.PhoneSetup
import dev.icode.mobile.domain.setup.ListenRules
import dev.icode.mobile.domain.setup.Readiness
import dev.icode.mobile.domain.voice.VoiceTrouble
import dev.icode.mobile.domain.voice.phoneLanguage
import dev.icode.mobile.ui.SharedFiles
import dev.icode.mobile.ui.copyText
import dev.icode.mobile.ui.help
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
    private val pear: PearHost,
    private val gateway: ICodeGateway,
    private val presence: PhonePresence,
    private val scope: CoroutineScope,
    private val show: () -> Unit,
    private val close: () -> Unit,
    private val open: () -> Unit,
    private val startListen: (Boolean) -> Unit,
    private val startTalk: () -> Unit,
) {
    private val context = pear.context
    private val prefs = context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)

    val pickers = AssistantPickers(
        photos = { pick(PhonePickActivity.Pick.Photos) },
        files = { pick(PhonePickActivity.Pick.Files) },
        camera = { pick(PhonePickActivity.Pick.Camera) }.takeIf { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) },
        screen = pear.phone?.let { phone -> { captureScreen(phone) } },
    )

    fun restoreState() {
        presence.restore(FloatingPanelSavedState.decode(prefs.getString(KEY_SAVED, null)))
    }

    fun persistState() {
        prefs.edit().putString(KEY_SAVED, presence.savedState().encode()).apply()
    }

    fun openIn(place: BackgroundPlace) = startMainActivity(NotificationLink.intent(context, NotificationLink.Work(place)))

    fun helpVoice(trouble: VoiceTrouble, live: Boolean) = trouble.help(live, gateway::dispatch, again = { if (live) startTalk() else startListen(false) }, show = ::openIn)

    fun openFileInEditor(location: String) {
        gateway.dispatch(ICodeIntent.OpenFile(location))
        openIn(BackgroundPlace.Editor)
    }

    fun openDiffInICode(change: GitChange) {
        gateway.dispatch(ICodeIntent.OpenDiff(change.path, change.staged))
        openIn(BackgroundPlace.DiffView)
    }

    fun openTerminalSession(sessionId: String) = startMainActivity(NotificationLink.intent(context, NotificationLink.Session(sessionId)))

    /**
     * Launches iCode's [MainActivity] BEFORE closing the overlay window so the still-visible
     * overlay preserves Android 14+ background-activity-launch eligibility across OEMs.
     */
    private fun startMainActivity(intent: Intent) {
        val launched = runCatching { context.startActivity(intent) }.isSuccess
        if (!launched) {
            runCatching {
                PendingIntent.getActivity(
                    context,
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
        allow(SystemPermission.Microphone)
    }

    fun queueMicTalk() {
        pendingMicTalk = true
        pendingMicListen = null
        allow(SystemPermission.Microphone)
    }

    private fun onPermissionFinished(
        permission: SystemPermission,
        granted: Boolean,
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

    /** Before the microphone opens: nothing can answer yet, or who listens is not settled. The panel asks that first ([SetUpPanel]). */
    fun asksFirst(snapshot: ICodeSnapshot?, want: PanelVoice): Boolean {
        if (snapshot == null) return false
        if (Readiness.answers(snapshot)) {
            if (ListenRules.ask(snapshot, phoneLanguage()) == null) return false
            presence.hearing = want
        }
        if (!presence.open) open()
        return true
    }

    /** What the microphone was tapped for, once it is settled who listens. */
    fun settled(snapshot: ICodeSnapshot): PanelVoice? = presence.hearing?.takeIf { ListenRules.ask(snapshot, phoneLanguage()) == null }?.also { presence.hearing = null }

    fun shareChat(title: String, text: String) {
        close()
        if (!SharedFiles.shareText(context, title, text, gateway::dispatch)) copyText(context, title, text, "Transcript copied", gateway::dispatch)
    }

    /**
     * Android's question for [permission], over the app under the panel (#73). The panel asks and is answered
     * itself, in iCode too: iCode's screen answers what its own pages ask, so nothing is asked twice.
     */
    fun allow(permission: SystemPermission) {
        val wasOpen = presence.open
        presence.addOpen = false
        presence.picking = true
        show()
        PhonePermissionActivity.start(context, permission) { granted ->
            presence.picking = false
            onPermissionFinished(permission, granted)
            if (wasOpen && !presence.open && !presence.talk && !presence.handsOff) open() else show()
        }
    }

    /**
     * Turn On, wherever the panel says that phone control is off. In one tap, the service takes the pear over, and
     * its panel opens again with the words typed ([comesBack]); else this one makes room for the page with the steps.
     */
    fun turnOnPhone(access: PhoneAccess) {
        presence.dismissPrompt()
        persistState()
        turnedOnAt = if (PhoneSetup.oneTap(access)) SystemClock.elapsedRealtime() else 0L
        gateway.dispatch(PhoneIntent.TurnOn)
        if (turnedOnAt == 0L) close() else show()
    }

    /** Gives an answer to the question that waits. */
    fun answer(does: Asked.Does) = when (does) {
        is Asked.Does.Send -> does.intents.forEach(gateway::dispatch)
        is Asked.Does.Allow -> allow(does.permission)
        Asked.Does.TurnOnPhone -> turnOnPhone(gateway.snapshot.value.phone)
        Asked.Does.OpenChat -> open()
    }

    /** This panel takes over from the one phone control was just turned on in. */
    fun comesBack(): Boolean = pear.phone != null && turnedOnAt != 0L && (SystemClock.elapsedRealtime() - turnedOnAt < COMES_BACK_MILLIS).also { turnedOnAt = 0L }

    private fun pick(pick: PhonePickActivity.Pick) {
        presence.addOpen = false
        presence.picking = true
        show()
        PhonePickActivity.start(context, pick, ::attach)
    }

    private fun captureScreen(phone: PhoneService) {
        presence.addOpen = false
        presence.picking = true
        show()
        scope.launch {
            delay(GIVE_WAY_MILLIS)
            val file = PhoneCapture.shot(phone)?.let { shot ->
                withContext(Dispatchers.IO) {
                    runCatching {
                        val (picture, uri) = pictureFile(context, SCREEN)
                        picture.writeBytes(shot.jpeg)
                        describe(context, uri)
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
        const val COMES_BACK_MILLIS = 10_000L

        /** When phone control was turned on from an open panel; 0 when it was not. The next holder of the pear reads it. */
        var turnedOnAt = 0L
    }
}
