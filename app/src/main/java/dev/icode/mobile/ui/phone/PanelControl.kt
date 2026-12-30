package dev.icode.mobile.ui.phone

import androidx.compose.runtime.snapshotFlow
import dev.icode.mobile.data.phone.PhoneService
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantStepRules
import dev.icode.mobile.domain.BackgroundPlace
import dev.icode.mobile.domain.ComposerRules
import dev.icode.mobile.domain.ICodeEffect
import dev.icode.mobile.domain.ICodeGateway
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.LiveVoiceIntent
import dev.icode.mobile.domain.PhoneIntent
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.domain.phone.PhoneOverlay
import dev.icode.mobile.domain.phone.PhoneOverlay.Look
import dev.icode.mobile.domain.voice.VoiceFrom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Controller for the floating assistant panel: voice, typing, routes, edits, hands-off runs, and persistence. */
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

    private val host = PanelHostBridge(service, gateway, presence, scope, show, ::close, ::open)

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
        dismissPermission = ::dismissPermission,
        pickers = host.pickers,
    )

    fun began(first: ICodeSnapshot) {
        heardId = first.voice.heard?.id ?: 0L
        ends = first.assistant.ended?.number
    }

    fun update(next: ICodeSnapshot) {
        presence.talk = next.voice.live.active
        heard(next)
        turns(next)
        reconcileRoutes(next.assistant)
    }

    fun tap() {
        val voice = now()?.voice
        if (voice?.live?.active == true) {
            if (voice.live.canInterrupt) return gateway.dispatch(LiveVoiceIntent.Interrupt)
            return open()
        }
        if (overlay().look == Look.Speaking || voice?.playbackActive == true) return gateway.dispatch(VoiceIntent.Silence)
        open()
        if (!presence.looking && !overlay().working && voice?.microphone == true && voice.away) listen(interrupt = false)
    }

    fun back() {
        when {
            presence.dismissSubView() -> show()
            presence.open -> close()
            presence.handsOff && askingCardNeedsIme(now()) -> open()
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

    fun handleBackgroundEffect(effect: ICodeEffect) = host.handleBackgroundEffect(effect, ::startBubbleListen, ::startBubbleTalk)

    private fun dismissPermission() { host.clearPendingMic(); presence.permissionPrompt = null; show() }

    private fun showApp() {
        if (now()?.phone?.lastAppLabel == null) {
            host.openIn(BackgroundPlace.Assistant)
            return
        }
        gateway.dispatch(PhoneIntent.ShowLastApp)
        close()
    }

    fun stop() { presence.stopping(); gateway.dispatch(ICodeIntent.StopAssistant) }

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
        val restored = rehydrateAttachments(service, state.workspace, entry.attachments)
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

    private fun openModel() { cancelListeningIfActive(); presence.openModel(); show() }
    private fun openChats() { cancelListeningIfActive(); presence.openChats(); show() }

    private fun listen() = listen(interrupt = true)

    private fun listen(interrupt: Boolean) {
        val voice = now()?.voice
        if (!interrupt && voice?.playbackActive == true) return
        if (voice?.microphone != true || !voice.away) return host.queueMicListen(interrupt)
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
        if (voice?.microphone != true || !voice.away) return host.queueMicTalk()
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

    private fun cancelListeningIfActive() {
        if (now()?.voice?.listening(VoiceFrom.Bubble) == true) gateway.dispatch(VoiceIntent.CancelListening)
    }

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
        assistant.turn?.let { turnChat = it.workspace to it.session }
        val end = assistant.ended?.number
        if (end != null && end != ends) {
            ends = end
            val here = turnChat?.let { it.first == assistant.workspace && it.second == assistant.session } != false
            val reply = assistant.messages.lastOrNull { it is AssistantMessage.Reply } as? AssistantMessage.Reply
            presence.ended(failed = here && assistant.failure != null, reply = reply?.text?.takeIf { here })
            turnChat = null
        }
        if (!hasActivePhoneWork(next) && presence.handsOff) { presence.resetHandsOff(); turnChat = null }
    }

    private fun reconcileRoutes(assistant: AssistantState) {
        if (!presence.nav.canPop && presence.renamingSessionId == null) return
        val rows = AssistantStepRules.rows(AssistantRules.entries(assistant))
        val entryKeys = rows.mapTo(HashSet()) { it.key }
        val stepKeys = HashSet<String>()
        rows.forEach { row ->
            when (row) {
                is AssistantEntry.Step -> stepKeys += row.key
                is AssistantEntry.Steps -> row.steps.forEach { stepKeys += it.key }
                else -> Unit
            }
        }
        val sessionIds = assistant.sessions.mapTo(HashSet()) { it.id }
        presence.reconcile(entryKeys, stepKeys, sessionIds)
    }

    private companion object {
        const val GIVE_WAY_MILLIS = 250L
    }
}
