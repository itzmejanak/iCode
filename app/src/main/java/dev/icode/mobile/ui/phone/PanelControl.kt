package dev.icode.mobile.ui.phone

import androidx.compose.runtime.snapshotFlow
import dev.icode.mobile.data.phone.PhoneService
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantStepRules
import dev.icode.mobile.domain.BackgroundPlace
import dev.icode.mobile.domain.ICodeGateway
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.VoiceIntent
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.domain.phone.PhoneOverlay
import dev.icode.mobile.domain.phone.PhoneOverlay.Look
import dev.icode.mobile.domain.voice.SpokenReplies
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.ui.screens.tools.sendable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Controller for the floating assistant panel: handles voice, typing, Talk mode,
 * typed inline routes/menus, message edit & take-back with attachments, step navigation,
 * hands-off phone runs, and process-death state persistence.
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
    private var talkSawSpeech = false
    private var talkResumeJob: Job? = null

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
        open = ::open,
        toggleAdd = ::toggleAdd,
        openModel = ::openModel,
        openChats = ::openChats,
        openInICode = { host.openIn(BackgroundPlace.Assistant) },
        openFileInEditor = host::openFileInEditor,
        openDiffInICode = host::openDiffInICode,
        openTerminalSession = host::openTerminalSession,
        providers = { host.openIn(BackgroundPlace.AssistantProviders) },
        settings = { host.openIn(BackgroundPlace.AssistantSettings) },
        persistDraft = host::persistState,
        pickers = host.pickers,
    )

    fun began(first: ICodeSnapshot) {
        heardId = first.voice.heard?.id ?: 0L
        ends = first.assistant.ended?.number
    }

    fun update(next: ICodeSnapshot) {
        heard(next)
        turns(next.assistant)
        talkOn(next)
        reconcileRoutes(next.assistant)
    }

    fun tap() {
        val voice = now()?.voice
        if (overlay().look == Look.Speaking || voice?.playbackActive == true) return gateway.dispatch(VoiceIntent.Silence)
        open()
        if (!presence.looking && !overlay().working && voice?.microphone == true) listen(interrupt = false)
    }

    fun back() {
        if (presence.dismissSubView()) show() else close()
    }

    fun close() {
        if (!presence.open) return
        cancelListeningIfActive(); host.persistState(); presence.closed(); clearTalkPending(); show()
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
        presence.draft = entry.text
        presence.attached = restored
        presence.editingLabel = if (isUnanswered) "Editing taken-back message" else "Editing message copy"
        presence.resetToChat()
        presence.typing = true
        if (isUnanswered) {
            gateway.dispatch(ICodeIntent.TakeBackAssistantMessage)
        }
        host.persistState()
        show()
    }

    suspend fun clearScreen() {
        snapshotFlow { presence.looking }.first { !it }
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
        if (!interrupt && now()?.voice?.playbackActive == true) return
        presence.typing = false
        presence.addOpen = false
        if (!presence.open) open()
        gateway.dispatch(VoiceIntent.Listen(VoiceFrom.Bubble, interrupt = interrupt))
        show()
    }

    private fun type() {
        presence.typing = true
        presence.addOpen = false
        val spoken = now()?.voice?.heard?.takeIf { it.from == VoiceFrom.Bubble && !it.final }?.text
        if (spoken.isNullOrBlank()) cancelListeningIfActive() else gateway.dispatch(VoiceIntent.FinishListening)
    }

    private fun talk() {
        presence.talk = !presence.talk
        if (presence.talk) return listen(interrupt = true)
        clearTalkPending()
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
        presence.clearEditBanner()
        presence.typing = false
        presence.addOpen = false
        if (presence.talk) {
            clearTalkPending()
            talkAfter = state.ended?.number ?: 0
        }
        host.persistState()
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
        host.persistState()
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
        if (!presence.talk || !presence.open) return clearTalkPending()
        if (next.voice.playbackActive) {
            talkSawSpeech = true
            talkResumeJob?.cancel()
            talkResumeJob = null
            return
        }
        val ended = (next.assistant.ended?.number ?: 0) > after && next.assistant.turn == null
        if (!ended || next.voice.listening(VoiceFrom.Bubble) || talkResumeJob != null) return
        val waitMs = if (talkSawSpeech || next.voice.spoken == SpokenReplies.Off) TALK_SETTLE_MILLIS else SPEECH_START_GRACE_MILLIS
        talkResumeJob = scope.launch {
            delay(waitMs)
            talkResumeJob = null
            val live = now() ?: return@launch
            if (!presence.talk || !presence.open || live.voice.playbackActive || live.voice.listening(VoiceFrom.Bubble)) return@launch
            clearTalkPending()
            listen(interrupt = false)
        }
    }

    private fun clearTalkPending() { talkAfter = null; talkSawSpeech = false; talkResumeJob?.cancel(); talkResumeJob = null }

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
        const val TALK_SETTLE_MILLIS = 200L
        const val SPEECH_START_GRACE_MILLIS = 350L
    }
}
