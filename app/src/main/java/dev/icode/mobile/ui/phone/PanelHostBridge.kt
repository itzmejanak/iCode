package dev.icode.mobile.ui.phone

import android.content.Context
import android.content.pm.PackageManager
import dev.icode.mobile.data.notify.NotificationLink
import dev.icode.mobile.data.phone.PhoneCapture
import dev.icode.mobile.data.phone.PhoneService
import dev.icode.mobile.domain.BackgroundPlace
import dev.icode.mobile.domain.GitChange
import dev.icode.mobile.domain.ICodeGateway
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.NoticeIntent
import dev.icode.mobile.domain.notices.PhoneNotices
import dev.icode.mobile.domain.phone.FloatingPanelSavedState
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

    fun openIn(place: BackgroundPlace) {
        close()
        service.startActivity(NotificationLink.intent(service, NotificationLink.Work(place)))
    }

    fun openFileInEditor(location: String) {
        gateway.dispatch(ICodeIntent.OpenFile(location))
        openIn(BackgroundPlace.Editor)
    }

    fun openDiffInICode(change: GitChange) {
        gateway.dispatch(ICodeIntent.OpenDiff(change.path, change.staged))
        openIn(BackgroundPlace.DiffView)
    }

    fun openTerminalSession(sessionId: String) {
        close()
        service.startActivity(NotificationLink.intent(service, NotificationLink.Session(sessionId)))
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
