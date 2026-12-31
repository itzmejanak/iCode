package dev.icode.mobile.ui.phone

import androidx.compose.runtime.snapshotFlow
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantTurnEnd
import dev.icode.mobile.domain.BackgroundPlace
import dev.icode.mobile.domain.ComposerRules
import dev.icode.mobile.domain.ICodeEffect
import dev.icode.mobile.domain.ICodeGateway
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.LiveVoiceIntent
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.PhoneIntent
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.phone.PearGround
import dev.icode.mobile.domain.phone.PhoneAccess
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.domain.phone.PhoneOverlay
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Controller for the floating assistant panel: voice, typing, routes, edits, hands-off runs, and persistence. */
internal class PanelControl(
    private val pear: PearHost,
    private val gateway: ICodeGateway,
    private val presence: PhonePresence,
    private val scope: CoroutineScope,
    private val now: () -> ICodeSnapshot?,
    private val overlay: () -> PhoneOverlay,
    private val ground: () -> PearGround,
    private val show: () -> Unit,
) {
    private var heardId = 0L
    private var ends: Int? = null

    private val host = PanelHostBridge(pear, gateway, presence, scope, show, ::close, ::open, ::startBubbleListen, ::startBubbleTalk)

    init {
        host.restoreState()
    }

    val actions = PanelActions(
        dispatch = gateway::dispatch,
        send = ::send,
        retry = ::retry,
        editMessage = ::editMessage,
        listen = ::listen,
        type = ::type,
        talk = ::talk,
        stop = ::stop,
        close = ::close,
        showApp = ::showApp,
        open = ::open,
        toggleAdd = ::toggleAdd,
        openModel = ::openModel,
        openChats = ::openChats,
        openInICode = { host.openIn(BackgroundPlace.Assistant) },
        openFileInEditor = host::openFileInEditor,
        openDiffInICode = host::openDiffInICode,
        openTerminalSession = host::openTerminalSession,
        providers = { host.openIn(BackgroundPlace.AssistantProviders) },
        agents = { host.openIn(BackgroundPlace.CodingAgents) },
        settings = { host.openIn(BackgroundPlace.AssistantSettings) },
        persistDraft = host::persistState,
        allow = host::allow,
        dismissPermission = ::dismissPermission,
        turnOnPhone = { host.turnOnPhone(now()?.phone ?: PhoneAccess()) },
        answer = host::answer,
        helpVoice = host::helpVoice,
        pickers = host.pickers,
    )

    fun began(first: ICodeSnapshot) {
        heardId = first.voice.heard?.id ?: 0L
        ends = first.assistant.ended?.number
        if (host.comesBack()) presence.opened(heardId)
    }

    fun update(next: ICodeSnapshot) {
        presence.talk = next.voice.live.active
        heard(next)
        turns(next)
        presence.moments.news(next)
        presence.reconcile(next.assistant)
        host.settled(next)?.let { want -> if (want == PanelVoice.Talk) talk() else listen() }
    }

    fun tap() {
        val voice = now()?.voice
        val asking = overlay().asking
        if (voice?.live?.active == true) {
            // While it asks, a tap is for the question: the chat has it whole.
            if (voice.live.canInterrupt && !asking) gateway.dispatch(LiveVoiceIntent.Interrupt) else open()
            return
        }
        if (overlay().look == PearState.Speaking) {
            // The bubble shows the question then, not the reading: one tap ends the one and opens the other.
            gateway.dispatch(VoiceIntent.Silence)
            if (!asking) return
        }
        open(failed = now()?.assistant?.ended?.takeIf { it.failed && presence.moments.last == PearState.of(it) })
        if (!presence.looking && !overlay().working && hears(voice)) listen(interrupt = false)
    }

    fun back() {
        when {
            presence.dismissSubView() -> show()
            presence.open -> close()
        }
    }

    fun close() {
        if (!presence.open) return
        host.clearPendingMic()
        if (now()?.voice?.live?.active != true) cancelListeningIfActive()
        host.persistState()
        presence.closed()
        show()
    }

    /** A chat to share: iCode's screen shares it while it is there, and the panel only gives way. */
    fun share(chat: ICodeEffect.ShareChat) = if (ground() == PearGround.Abroad) host.shareChat(chat.title, chat.text) else close()

    /** The microphone is allowed, and works here: in iCode, and over other apps while phone control holds it. */
    private fun hears(voice: VoiceState?) = voice?.microphone == true && (voice.away || ground() != PearGround.Abroad)

    private fun dismissPermission() { host.clearPendingMic(); presence.dismissPrompt(); show() }

    private fun showApp() {
        if (now()?.phone?.lastAppLabel == null) {
            host.openIn(BackgroundPlace.Assistant)
            return
        }
        gateway.dispatch(PhoneIntent.ShowLastApp)
        close()
    }

    fun stop() = gateway.dispatch(ICodeIntent.StopAssistant)

    private fun retry() {
        val state = now()?.assistant ?: return
        if (state.running) return
        if (AssistantRules.unanswered(state) != null) return gateway.dispatch(ICodeIntent.RetryAssistantMessage)
        val lastUser = state.messages.lastOrNull { it is AssistantMessage.User } as? AssistantMessage.User ?: return
        if (lastUser.text.isNotBlank()) gateway.dispatch(ICodeIntent.SendAssistantMessage(lastUser.text, aloud = true))
    }

    /**
     * Loads [entry]'s text and re-hydrated attachments into the composer. When [entry] is the last
     * unanswered message (and idle), takes it back out of the chat AFTER copying any needed files
     * to cache so sending replaces it cleanly.
     */
    private fun editMessage(entry: AssistantEntry.Said) {
        val state = now()?.assistant ?: return
        val restored = rehydrateAttachments(pear.context, state.workspace, entry.attachments)
        val isUnanswered = AssistantRules.unanswered(state) == entry.key
        presence.draft = entry.text; presence.attached = restored
        presence.editingLabel = if (isUnanswered) "Editing taken-back message" else "Editing message copy"
        presence.resetToChat(); presence.typing = true
        if (isUnanswered) gateway.dispatch(ICodeIntent.TakeBackAssistantMessage)
        host.persistState(); show()
    }

    suspend fun clearScreen() {
        snapshotFlow { presence.looking }.first { !it }
        if (!hasActivePhoneWork(now())) return
        val shown = presence.open
        if (!shown && presence.handsOff) return
        if (shown) cancelListeningIfActive()
        host.persistState()
        presence.cleared()
        show()
        if (shown) delay(GIVE_WAY_MILLIS)
    }

    fun finish(what: PhoneFinish) { scope.launch { presence.chose(what) } }

    private fun open() = open(failed = null)

    /** The panel on the chat shown; on the one whose turn [failed], which says why, though another was. */
    private fun open(failed: AssistantTurnEnd?) {
        presence.opened(latestVoiceId = now()?.voice?.heard?.id ?: 0L)
        if (failed?.session != null) {
            gateway.dispatch(ICodeIntent.OpenAssistantPlace(failed.workspace))
            gateway.dispatch(ICodeIntent.OpenAssistantSession(failed.session))
        } else if (now()?.assistant?.opened != true) {
            gateway.dispatch(ICodeIntent.OpenAssistant(inWorkspace = true))
        }
        show()
    }

    private fun toggleAdd() { if (!presence.addOpen) cancelListeningIfActive(); presence.openAdd(!presence.addOpen); show() }
    private fun openModel() { cancelListeningIfActive(); presence.openModel(); show() }
    private fun openChats() { cancelListeningIfActive(); presence.openChats(); show() }

    private fun listen() = listen(interrupt = true)

    private fun listen(interrupt: Boolean) {
        val voice = now()?.voice
        if (!interrupt && voice?.playbackActive == true) return
        if (host.asksFirst(now(), PanelVoice.Listen)) return show()
        if (!hears(voice)) return host.queueMicListen(interrupt)
        startBubbleListen(interrupt)
    }

    private fun startBubbleListen(interrupt: Boolean) {
        presence.permissionPrompt = null
        presence.typing = false
        presence.addOpen = false
        if (!presence.open) open()
        gateway.dispatch(VoiceIntent.Listen(VoiceFrom.Bubble, interrupt = interrupt))
        show()
    }

    private fun type() {
        host.clearPendingMic()
        presence.permissionPrompt = null
        presence.typing = true
        presence.addOpen = false
        val spoken = now()?.voice?.heard?.takeIf { it.from == VoiceFrom.Bubble && !it.final }?.text
        if (spoken.isNullOrBlank()) cancelListeningIfActive() else gateway.dispatch(VoiceIntent.FinishListening)
    }

    private fun talk() {
        val voice = now()?.voice
        if (voice?.live?.active == true) {
            presence.talk = false
            gateway.dispatch(LiveVoiceIntent.Stop)
            return show()
        }
        if (host.asksFirst(now(), PanelVoice.Talk)) return show()
        if (!hears(voice)) return host.queueMicTalk()
        startBubbleTalk()
    }

    private fun startBubbleTalk() {
        presence.permissionPrompt = null
        presence.talk = true
        presence.typing = false
        presence.addOpen = false
        presence.closed()
        gateway.dispatch(LiveVoiceIntent.Start(VoiceFrom.Bubble))
        show()
    }

    private fun cancelListeningIfActive() { if (now()?.voice?.listening(VoiceFrom.Bubble) == true) gateway.dispatch(VoiceIntent.CancelListening) }

    private fun send(text: String) {
        val snapshot = now() ?: return
        val state = snapshot.assistant
        val files = presence.attached
        if (!ComposerRules.sendable(state, snapshot.codingAgents, text, files.map { it.kind })) return
        cancelListeningIfActive()
        if (!state.opened) gateway.dispatch(ICodeIntent.OpenAssistant(inWorkspace = true))
        gateway.dispatch(ICodeIntent.SendAssistantMessage(text.trim(), files.map { it.location }, aloud = true))
        presence.draft = ""
        presence.attached = emptyList()
        presence.clearEditBanner()
        presence.typing = false
        presence.addOpen = false
        host.persistState()
        show()
    }

    private fun heard(next: ICodeSnapshot) {
        val heard = next.voice.heard?.takeIf { it.from == VoiceFrom.Bubble && it.final && it.id != heardId } ?: return
        heardId = heard.id
        if (next.voice.live.active) return
        val words = heard.sent ?: return
        val said = listOf(presence.draft, words).filter(String::isNotBlank).joinToString(" ")
        if (!presence.typing && (next.assistant.turn == null || next.assistant.replying)) return send(said)
        presence.draft = said
        presence.typing = true
        host.persistState()
    }

    private fun turns(next: ICodeSnapshot) {
        val assistant = next.assistant
        val end = assistant.ended
        if (end != null && end.number != ends) {
            ends = end.number
            val here = end.workspace == assistant.workspace && end.session == assistant.session
            val reply = assistant.messages.lastOrNull { it is AssistantMessage.Reply } as? AssistantMessage.Reply
            presence.ended(end, reply?.text?.takeIf { here }, away = ground() != PearGround.Chat, aloud = next.voice.live.active)
        }
        if (!hasActivePhoneWork(next) && presence.handsOff) presence.resetHandsOff()
    }

    private companion object {
        const val GIVE_WAY_MILLIS = 250L
    }
}
