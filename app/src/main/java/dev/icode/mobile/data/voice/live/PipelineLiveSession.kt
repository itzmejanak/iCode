package dev.icode.mobile.data.voice.live

import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.domain.AssistantLiveState
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.voice.BargeInAction
import dev.icode.mobile.domain.voice.DualStageBargeIn
import dev.icode.mobile.domain.voice.Heard
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceTransport
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.SpokenOver
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceTurnTimes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Live conversation with any listener, assistant and voice (#67): hear the user, send their words,
 * follow the answer, and again.
 *
 * The microphone stays open while the assistant speaks or works, and a sound does no more than pause
 * the voice: what happens next depends on the words, if there were any ([SpokenOver]). A noise, or an
 * "okay", and the assistant goes on from the same place. Its work is stopped by "stop" alone; anything
 * else said meanwhile waits until the work is done.
 */
internal class PipelineLiveSession(
    private val snapshots: StateFlow<ICodeSnapshot>,
    /** Streaming text arrives here, off [snapshots], so a token never rebuilds the whole app state. */
    private val assistantLive: StateFlow<AssistantLiveState>,
    private val listening: LiveListening,
    private val assistant: LiveAssistantBridge,
    private val speech: LiveSpeech,
    private val microphone: () -> Flow<LiveAudioFrame>,
    private val muted: () -> Boolean,
) : LiveTransport {
    override val kind = LiveVoiceTransport.StreamingPipeline

    private enum class Signal { Tap, Voice }

    private class Failed(message: String) : Exception(message)

    private val signals = Channel<Signal>(Channel.CONFLATED)

    /** The words of someone who spoke over the assistant are being heard: what else is heard says nothing new. */
    @Volatile private var askingWho = false

    override fun interrupt() {
        signals.trySend(Signal.Tap)
    }

    override fun pause(on: Boolean) = speech.pause(on)

    override suspend fun quiet() = speech.hush(turn = true)

    override fun onMuteChanged(muted: Boolean) {
        if (muted) listening.stop()
    }

    override suspend fun run(events: LiveTransportEvents) {
        var next: String? = null
        try {
            while (true) {
                val ended = turnsEnded()
                val words = next
                next = when {
                    words != null -> {
                        assistant.send(words)
                        follow(ended, events)
                    }
                    // Already at work: this conversation began, or it was told to stop, a moment ago.
                    snapshots.value.assistant.running -> follow(ended, events)
                    muted() -> {
                        events.onPhase(LiveVoicePhase.Muted)
                        snapshots.first { !muted() }
                        null
                    }
                    else -> listen(events)
                }
            }
        } catch (failed: Failed) {
            events.onError(failed.message.orEmpty())
        } finally {
            listening.stop()
            withContext(NonCancellable) { speech.hush(turn = true) }
            speech.hold(false)
            speech.pause(false)
        }
    }

    /** The user's next words; null when there were none. It says that it listens once it does. */
    private suspend fun listen(events: LiveTransportEvents): String? {
        events.onUserTranscript("")
        val heard = hear(lead = false, patience = null, events)
        heard?.sent?.let { return it }
        val problem = heard?.problem ?: return null
        if (!heard.wordless) throw Failed(problem)
        delay(SILENCE_RETRY_MILLIS)
        return null
    }

    /** One hearing, to its end; null when it was muted, or no word came within [patience]. */
    private suspend fun hear(lead: Boolean, patience: Long?, events: LiveTransportEvents): Heard? {
        val before = snapshots.value.voice.heard?.id
        var shown = if (askingWho) "" else null
        fun mine(state: ICodeSnapshot) = state.voice.heard?.takeIf { it.from == VoiceFrom.Live && it.id != before }
        listening.start(lead)
        if (patience != null) {
            withTimeoutOrNull(patience) { snapshots.first { state -> mine(state)?.let { it.final || it.text.isNotBlank() } == true } } ?: run {
                listening.stop()
                return null
            }
        }
        return mine(
            snapshots.first { state ->
                val heard = mine(state)
                if (heard != null && heard.problem == null && heard.text != shown) {
                    shown = heard.text
                    events.onUserTranscript(heard.text)
                    events.onPhase(LiveVoicePhase.Listening)
                }
                muted() || heard?.final == true
            },
        )?.takeIf { it.final }
    }

    /** Follows the turn in hand until it is over and heard: what the user said meanwhile that is still to be sent, if anything. */
    private suspend fun follow(ended: Int, events: LiveTransportEvents): String? = coroutineScope {
        val since = System.nanoTime()
        while (signals.tryReceive().isSuccess) { /* an earlier turn's */ }
        events.onAssistantTranscript("")
        launch { mirror(since, events) }
        var watch = watch(events)
        val over = launch { awaitOver(ended) }
        var later: String? = null
        try {
            while (true) {
                val signal = select<Signal?> { over.onJoin { null }; signals.onReceive { it } } ?: break
                val talked = snapshots.value.voice.speaking
                if (signal == Signal.Tap && !talked) {
                    // Nothing is said that a tap could cut short: it cancels, as the screen says it does.
                    speech.hush(turn = true)
                    assistant.stop()
                    return@coroutineScope null
                }
                if (signal == Signal.Tap) events.onCutIn()
                if (signal == Signal.Tap) speech.hush(turn = true) else speech.hold(true)
                // Another app's recognizer, or one with a microphone of its own, needs this one closed.
                val shares = listener == SpeechProviderKind.Local
                if (!shares) watch.cancelAndJoin()
                val said = askWho(shares, events)
                val state = snapshots.value.assistant
                val meant = SpokenOver.of(said, asked = asks(state))
                if (signal == Signal.Voice && talked && meant != SpokenOver.Nothing) events.onCutIn()
                when (meant) {
                    SpokenOver.Nothing -> Unit
                    SpokenOver.Quiet -> speech.hush(turn = true)
                    SpokenOver.Stop -> {
                        speech.hush(turn = true)
                        assistant.stop()
                        return@coroutineScope null
                    }
                    SpokenOver.Words -> {
                        // What it says later of the same work is still to be heard.
                        speech.hush(turn = false)
                        when {
                            state.replying -> assistant.send(said.orEmpty())
                            !state.running -> return@coroutineScope both(later, said)
                            hasWorked(state) -> later = both(later, said)
                            else -> {
                                assistant.stop()
                                withTimeoutOrNull(STOP_MILLIS) { snapshots.first { !it.assistant.running } }
                                return@coroutineScope both(later, said)
                            }
                        }
                    }
                }
                speech.setVolume(DualStageBargeIn.FULL_VOLUME)
                speech.hold(false)
                events.onPhase(phase(snapshots.value))
                if (!shares) watch = watch(events)
            }
            snapshots.value.assistant.failure?.let { throw Failed(it) }
            events.onTurnCompleted("", lastReply(snapshots.value.assistant))
            later
        } finally {
            speech.hold(false)
            speech.setVolume(DualStageBargeIn.FULL_VOLUME)
            coroutineContext.cancelChildren()
        }
    }

    private suspend fun askWho(shares: Boolean, events: LiveTransportEvents): String? {
        askingWho = true
        return try {
            // This phone's own recognizer ends by itself when no one speaks; the others are given only so long.
            hear(lead = true, patience = if (shares) null else if (listener.live) WORDS_MILLIS else UPLOAD_MILLIS, events)?.sent
        } finally {
            askingWho = false
        }
    }

    /** Listens for someone talking over the assistant, and asks for their words. */
    private fun CoroutineScope.watch(events: LiveTransportEvents): Job = launch {
        val bargeIn = DualStageBargeIn()
        microphone().catch { events.onAecState(false) }.collect { frame ->
            events.onAecState(frame.aecActive)
            if (muted() || askingWho) return@collect bargeIn.reset()
            when (bargeIn.observe(frame.vadProb, frame.rms, speech.rms, frame.aecActive)) {
                BargeInAction.Duck -> speech.setVolume(DualStageBargeIn.DUCK_VOLUME)
                BargeInAction.RestoreVolume -> speech.setVolume(DualStageBargeIn.FULL_VOLUME)
                BargeInAction.Listen -> signals.trySend(Signal.Voice)
                BargeInAction.None -> Unit
            }
        }
    }

    /** The conversation's phase and the assistant's words as they come, and once, how long the first of them took. */
    private suspend fun mirror(since: Long, events: LiveTransportEvents) = coroutineScope {
        fun elapsed() = (System.nanoTime() - since) / 1_000_000L
        var times = VoiceTurnTimes()
        launch {
            assistantLive.map { it.live?.text.orEmpty() }.distinctUntilChanged().collect { text ->
                if (text.isBlank()) return@collect
                if (times.firstWords == null) times = times.copy(firstWords = elapsed())
                events.onAssistantTranscript(text)
            }
        }
        snapshots.map(::phase).distinctUntilChanged().collect { phase ->
            if (phase == LiveVoicePhase.Speaking && times.firstSound == null) {
                times = times.copy(firstSound = elapsed())
                BackendLog.d(TAG, "Live turn: $times")
            }
            if (!muted() && !askingWho) events.onPhase(phase)
        }
    }

    private suspend fun awaitOver(ended: Int) {
        withTimeoutOrNull(START_MILLIS) { snapshots.first { it.assistant.running || turnsEnded(it.assistant) > ended } }
            ?: throw Failed("The assistant did not answer")
        snapshots.first { turnsEnded(it.assistant) > ended && !it.assistant.running }
        if (snapshots.value.assistant.failure != null) return
        // Its voice may only just be starting.
        withTimeoutOrNull(SPEECH_START_MILLIS) { snapshots.first { it.voice.ttsPlaybackActive } }
        snapshots.first { !it.voice.ttsPlaybackActive }
    }

    private val listener get() = snapshots.value.voice.chosen(SpeechWay.Listening).kind

    private fun phase(state: ICodeSnapshot) = if (state.voice.speaking) LiveVoicePhase.Speaking else LiveVoicePhase.Thinking

    private fun turnsEnded(state: AssistantState = snapshots.value.assistant): Int = state.ended?.number ?: 0

    /** It has put a question, in so many words or on a card: "yes" is an answer. */
    private fun asks(state: AssistantState): Boolean =
        state.clarification != null || state.approval != null || state.pause != null ||
            (assistantLive.value.live?.text?.ifBlank { null } ?: lastReply(state)).trimEnd().endsWith('?')

    /** It has used a tool this turn: there is work to lose, not only words. */
    private fun hasWorked(state: AssistantState): Boolean =
        state.messages.takeLastWhile { it !is AssistantMessage.User }.any { it is AssistantMessage.Reply && it.calls.isNotEmpty() }

    private fun both(first: String?, then: String?): String = listOfNotNull(first, then).joinToString(" ")

    private fun lastReply(state: AssistantState): String = (state.messages.lastOrNull() as? AssistantMessage.Reply)?.text.orEmpty()

    private companion object {
        const val TAG = "Voice"
        const val SILENCE_RETRY_MILLIS = 300L
        const val SPEECH_START_MILLIS = 400L
        const val START_MILLIS = 10_000L
        const val STOP_MILLIS = 5_000L

        /** How long a live recognizer has for its first word, and one that answers only once the user stops for all of them. */
        const val WORDS_MILLIS = 2_500L
        const val UPLOAD_MILLIS = 8_000L
    }
}
