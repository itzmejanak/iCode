package dev.icode.mobile.ui.phone

import android.content.pm.PackageManager
import androidx.compose.runtime.snapshotFlow
import dev.icode.mobile.data.notify.NotificationLink
import dev.icode.mobile.data.phone.PhoneCapture
import dev.icode.mobile.data.phone.PhoneService
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.BackgroundPlace
import dev.icode.mobile.domain.ICodeGateway
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.NoticeIntent
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.notices.PhoneNotices
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.domain.phone.PhoneOverlay
import dev.icode.mobile.domain.phone.PhoneOverlay.Look
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.ui.screens.tools.AssistantPickers
import dev.icode.mobile.ui.screens.tools.DraftFile
import dev.icode.mobile.ui.screens.tools.attachedWith
import dev.icode.mobile.ui.screens.tools.describe
import dev.icode.mobile.ui.screens.tools.pictureFile
import dev.icode.mobile.ui.screens.tools.sendable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Controller for the floating assistant panel (15-state Floating Assistant spec):
 * handles voice listening, typing, Talk mode, inline trays/drawers, hands-off phone runs,
 * screen capture, and retry actions.
 */
internal class PanelControl(
    private val service: PhoneService,
    private val gateway: ICodeGateway,
    private val presence: PhonePresence,
    private val scope: CoroutineScope,
    private val now: () -> ICodeSnapshot?,
    private val overlay: () -> PhoneOverlay,
    private val show: () -> Unit,
) {
    private var heardId = 0L
    private var ends: Int? = null
    private var turnChat: Pair<String?, String>? = null
    private var talkAfter: Int? = null

    private val pickers = AssistantPickers(
        photos = { pick(PhonePickActivity.Pick.Photos) },
        files = { pick(PhonePickActivity.Pick.Files) },
        camera = { pick(PhonePickActivity.Pick.Camera) }.takeIf { service.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) },
        screen = ::captureScreen,
    )

    val actions = PanelActions(
        dispatch = gateway::dispatch,
        send = ::send,
        retry = ::retry,
        listen = ::listen,
        type = ::type,
        talk = ::talk,
        stop = ::stop,
        close = ::close,
        open = ::open,
        toggleAdd = ::toggleAdd,
        openModel = ::openModel,
        openChats = ::openChats,
        openInICode = { openIn(BackgroundPlace.Assistant) },
        providers = { openIn(BackgroundPlace.AssistantProviders) },
        settings = { openIn(BackgroundPlace.AssistantSettings) },
        pickers = pickers,
    )

    fun began(first: ICodeSnapshot) {
        heardId = first.voice.heard?.id ?: 0L
        ends = first.assistant.ended?.number
    }

    fun update(next: ICodeSnapshot) {
        heard(next)
        turns(next.assistant)
        talkOn(next)
    }

    /** Bubble tapped: while speaking, silence it; otherwise open panel (and listen when idle + mic granted). */
    fun tap() {
        if (overlay().look == Look.Speaking) return gateway.dispatch(VoiceIntent.Silence)
        open()
        if (!presence.looking && !overlay().working && now()?.voice?.microphone == true) listen()
    }

    /** Back button: close any open inline sub-view (Chats, Model, Add) first, otherwise close the panel. */
    fun back() {
        if (presence.dismissSubView()) {
            show()
            return
        }
        close()
    }

    /** Closes the floating panel and cancels active voice listening. */
    fun close() {
        if (!presence.open) return
        cancelListeningIfActive()
        presence.closed()
        talkAfter = null
        show()
    }

    fun stop() {
        presence.stopping()
        gateway.dispatch(ICodeIntent.StopAssistant)
    }

    /** Retries the last failed turn or resends the last user message (State 8 & State 15). */
    private fun retry() {
        val state = now()?.assistant ?: return
        if (state.running) return
        if (AssistantRules.unanswered(state) != null) {
            gateway.dispatch(ICodeIntent.RetryAssistantMessage)
            return
        }
        val lastUser = state.messages.lastOrNull { it is AssistantMessage.User } as? AssistantMessage.User ?: return
        if (lastUser.text.isNotBlank()) {
            gateway.dispatch(ICodeIntent.SendAssistantMessage(lastUser.text, aloud = true))
        }
    }

    /** The turn is about to act: wait while the user is looking, then clear the panel before the act. */
    suspend fun clearScreen() {
        snapshotFlow { presence.looking }.first { !it }
        val shown = presence.open
        if (shown) cancelListeningIfActive()
        presence.cleared()
        show()
        if (shown) delay(GIVE_WAY_MILLIS)
    }

    fun finish(what: PhoneFinish) {
        scope.launch { presence.chose(what) }
    }

    private fun open() {
        presence.opened(latestVoiceId = now()?.voice?.heard?.id ?: 0L)
        if (now()?.assistant?.opened != true) gateway.dispatch(ICodeIntent.OpenAssistant(inWorkspace = true))
        show()
    }

    private fun toggleAdd() {
        val opening = !presence.addOpen
        if (opening) cancelListeningIfActive()
        presence.openAdd(opening)
        show()
    }

    private fun openModel() {
        cancelListeningIfActive()
        presence.openModel()
        show()
    }

    private fun openChats() {
        cancelListeningIfActive()
        presence.openChats()
        show()
    }

    private fun listen() {
        presence.typing = false
        presence.addOpen = false
        if (!presence.open) open()
        gateway.dispatch(VoiceIntent.Listen(VoiceFrom.Bubble))
        show()
    }

    private fun type() {
        presence.typing = true
        presence.addOpen = false
        val spoken = now()?.voice?.heard?.takeIf { it.from == VoiceFrom.Bubble && !it.final }?.text
        if (spoken.isNullOrBlank()) {
            cancelListeningIfActive()
        } else {
            gateway.dispatch(VoiceIntent.FinishListening)
        }
    }

    private fun talk() {
        presence.talk = !presence.talk
        if (presence.talk) return listen()
        talkAfter = null
        cancelListeningIfActive()
    }

    private fun cancelListeningIfActive() {
        if (now()?.voice?.listening(VoiceFrom.Bubble) == true) gateway.dispatch(VoiceIntent.CancelListening)
    }

    private fun send(text: String) {
        val state = now()?.assistant ?: return
        val files = presence.attached
        if (!sendable(state, text, files)) return
        cancelListeningIfActive()
        if (!state.opened) gateway.dispatch(ICodeIntent.OpenAssistant(inWorkspace = true))
        gateway.dispatch(ICodeIntent.SendAssistantMessage(text.trim(), files.map { it.location }, aloud = true))
        presence.draft = ""
        presence.attached = emptyList()
        presence.typing = false
        presence.addOpen = false
        if (presence.talk) talkAfter = state.ended?.number ?: 0
        show()
    }

    private fun heard(next: ICodeSnapshot) {
        val heard = next.voice.heard?.takeIf { it.from == VoiceFrom.Bubble && it.final && it.id != heardId } ?: return
        heardId = heard.id
        val words = heard.sent ?: return run { presence.talk = false }
        val said = listOf(presence.draft, words).filter(String::isNotBlank).joinToString(" ")
        if (!presence.typing && (next.assistant.turn == null || next.assistant.replying)) return send(said)
        presence.draft = said
        presence.typing = true
    }

    private fun turns(assistant: AssistantState) {
        assistant.turn?.let { turnChat = it.workspace to it.session }
        val end = assistant.ended?.number ?: return
        if (end == ends) return
        ends = end
        val here = turnChat?.let { it.first == assistant.workspace && it.second == assistant.session } != false
        val reply = assistant.messages.lastOrNull { it is AssistantMessage.Reply } as? AssistantMessage.Reply
        presence.ended(failed = here && assistant.failure != null, reply = reply?.text?.takeIf { here })
        turnChat = null
    }

    private fun talkOn(next: ICodeSnapshot) {
        val after = talkAfter ?: return
        if (!presence.talk || !presence.open) return run { talkAfter = null }
        val ended = (next.assistant.ended?.number ?: 0) > after && next.assistant.turn == null
        if (ended && !next.voice.speaking && !next.voice.listening(VoiceFrom.Bubble)) {
            talkAfter = null
            listen()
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
        open()
    }

    private fun openIn(place: BackgroundPlace) {
        close()
        service.startActivity(NotificationLink.intent(service, NotificationLink.Work(place)))
    }

    private companion object {
        const val GIVE_WAY_MILLIS = 250L
        const val SCREEN = "screen"
    }
}
