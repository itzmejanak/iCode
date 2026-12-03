package dev.icode.mobile.ui.phone

import android.content.pm.PackageManager
import androidx.compose.runtime.snapshotFlow
import dev.icode.mobile.data.notify.NotificationLink
import dev.icode.mobile.data.phone.PhoneCapture
import dev.icode.mobile.data.phone.PhoneService
import dev.icode.mobile.domain.AssistantMessage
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
 * What the floating panel does (docs/voice-and-phone-control.md; owner's design, 2026-12-03), for the
 * overlays that draw it ([PhoneOverlays]): opened from the bubble, listening; what it sends, and what it
 * hears; Talk; the turn it follows to its end, hands-off or not ([PhonePresence]); the screen cleared
 * for a turn's act; and the files picked over it. Each change is shown through [show].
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
    /** The last hearing for the panel already acted on, so one is sent once. */
    private var heardId = 0L

    /** The turns ended so far ([AssistantState.ended]): one more is a turn just done. */
    private var ends: Int? = null

    /** The chat of the turn in hand: its end shows its reply only where that chat is shown. */
    private var turnChat: Pair<String?, String>? = null

    /** Talk sent a message: once more turns than this have ended, and the answer is read, it listens again. */
    private var talkAfter: Int? = null

    private val pickers = AssistantPickers(
        photos = { pick(PhonePickActivity.Pick.Photos) },
        files = { pick(PhonePickActivity.Pick.Files) },
        camera = { pick(PhonePickActivity.Pick.Camera) }.takeIf { service.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) },
        screen = ::captureScreen,
    )

    val actions = PanelActions(
        dispatch = gateway::dispatch, send = ::send, listen = ::listen, type = ::type, talk = ::talk, stop = ::stop, close = ::close, open = ::open,
        openInICode = { openIn(BackgroundPlace.Assistant) }, providers = { openIn(BackgroundPlace.AssistantProviders) }, pickers = pickers,
    )

    /** The first snapshot: what was heard and ended before the overlays came is not acted on. */
    fun began(first: ICodeSnapshot) {
        heardId = first.voice.heard?.id ?: 0L
        ends = first.assistant.ended?.number
    }

    /** Each snapshot: a hearing ended, a turn followed or ended, Talk going on. */
    fun update(next: ICodeSnapshot) {
        heard(next)
        turns(next.assistant)
        talkOn(next)
    }

    /** The bubble tapped: while it speaks, silenced; else the panel opens — listening when it opens to ask. */
    fun tap() {
        if (overlay().look == Look.Speaking) return gateway.dispatch(VoiceIntent.Silence)
        open()
        if (!presence.looking && !overlay().working && now()?.voice?.microphone == true) listen()
    }

    /** The panel closed — a touch outside it, Back, its handle — and nothing heard is sent behind the user's back. */
    fun close() {
        if (!presence.open) return
        if (now()?.voice?.listening(VoiceFrom.Bubble) == true) gateway.dispatch(VoiceIntent.CancelListening)
        presence.closed()
        talkAfter = null
        show()
    }

    fun stop() {
        presence.stopping()
        gateway.dispatch(ICodeIntent.StopAssistant)
    }

    /** The turn is about to act: once the user is done looking, the panel gives way, its window gone before the act. */
    suspend fun clearScreen() {
        snapshotFlow { presence.looking }.first { !it }
        val shown = presence.open
        if (shown && now()?.voice?.listening(VoiceFrom.Bubble) == true) gateway.dispatch(VoiceIntent.CancelListening)
        presence.cleared()
        show()
        if (shown) delay(GIVE_WAY_MILLIS)
    }

    fun finish(what: PhoneFinish) {
        scope.launch { presence.chose(what) }
    }

    private fun open() {
        presence.opened()
        // Not opened yet: the open workspace's chats, else those in no workspace (docs/design-and-navigation.md).
        if (now()?.assistant?.opened != true) gateway.dispatch(ICodeIntent.OpenAssistant(inWorkspace = true))
        show()
    }

    private fun listen() {
        presence.typing = false
        if (!presence.open) open()
        gateway.dispatch(VoiceIntent.Listen(VoiceFrom.Bubble))
        show()
    }

    /** The keyboard while it listens: listening stops, and what was heard waits in the field. */
    private fun type() {
        presence.typing = true
        gateway.dispatch(VoiceIntent.FinishListening)
    }

    private fun talk() {
        presence.talk = !presence.talk
        if (presence.talk) return listen()
        talkAfter = null
        if (now()?.voice?.listening(VoiceFrom.Bubble) == true) gateway.dispatch(VoiceIntent.CancelListening)
    }

    /** Sent to the chat shown with its files, answered aloud as Spoken replies says; the panel stays open, for the answer. */
    private fun send(text: String) {
        val state = now()?.assistant ?: return
        val files = presence.attached
        if (!sendable(state, text, files)) return
        if (!state.opened) gateway.dispatch(ICodeIntent.OpenAssistant(inWorkspace = true))
        gateway.dispatch(ICodeIntent.SendAssistantMessage(text.trim(), files.map { it.location }, aloud = true))
        presence.draft = ""
        presence.attached = emptyList()
        presence.typing = false
        if (presence.talk) talkAfter = state.ended?.number ?: 0
        show()
    }

    /**
     * A hearing for the panel ended: its words sent — unless the user chose to type, or a turn works and
     * waits on no answer, when they wait in the field. Nothing heard ends Talk, and says why in the panel.
     */
    private fun heard(next: ICodeSnapshot) {
        val heard = next.voice.heard?.takeIf { it.from == VoiceFrom.Bubble && it.final && it.id != heardId } ?: return
        heardId = heard.id
        val words = heard.sent ?: return run { presence.talk = false }
        val said = listOf(presence.draft, words).filter(String::isNotBlank).joinToString(" ")
        if (!presence.typing && (next.assistant.turn == null || next.assistant.replying)) return send(said)
        presence.draft = said
        presence.typing = true
    }

    /** The turn in hand followed to its chat; one just ended shows what it did, as [PhonePresence.ended] says. */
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

    /** Talk: the message it sent answered, and the answer read, it listens again. */
    private fun talkOn(next: ICodeSnapshot) {
        val after = talkAfter ?: return
        if (!presence.talk || !presence.open) return run { talkAfter = null }
        val ended = (next.assistant.ended?.number ?: 0) > after && next.assistant.turn == null
        if (ended && !next.voice.speaking && !next.voice.listening(VoiceFrom.Bubble)) {
            talkAfter = null
            listen()
        }
    }

    /** Photos, files or the camera: the panel gives way to the phone's picker, and comes back with what was picked. */
    private fun pick(pick: PhonePickActivity.Pick) {
        presence.picking = true
        show()
        PhonePickActivity.start(service, pick, ::attach)
    }

    /** A picture of the screen under the panel, which gives way for it: it goes with the message as a photo would. */
    private fun captureScreen() {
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
        // Started straight from the service: a bound accessibility service may start activities from the background.
        service.startActivity(NotificationLink.intent(service, NotificationLink.Work(place)))
    }

    private companion object {
        /** How long the panel takes to give way, and its window to go, before an act or a capture. */
        const val GIVE_WAY_MILLIS = 250L
        const val SCREEN = "screen"
    }
}
