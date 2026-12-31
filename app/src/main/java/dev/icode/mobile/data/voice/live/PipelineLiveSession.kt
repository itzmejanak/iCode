package dev.icode.mobile.data.voice.live

import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.domain.Asked
import dev.icode.mobile.domain.AssistantLiveState
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.voice.DualStageBargeIn
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceTransport
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.SpokenOver
import dev.icode.mobile.domain.voice.VoiceTurnTimes
import dev.icode.mobile.domain.voice.phoneLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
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
 * else said meanwhile waits until the work is done. A question that waits ([Asked]) is listened to like the
 * user's own turn: "yes" and "no" answer it, and other words take its place.
 */
internal class PipelineLiveSession(
    private val snapshots: StateFlow<ICodeSnapshot>,
    /** Streaming text arrives here, off [snapshots], so a token never rebuilds the whole app state. */
    private val assistantLive: StateFlow<AssistantLiveState>,
    private val listening: LiveListening,
    private val assistant: LiveAssistantBridge,
    private val speech: LiveSpeech,
    microphone: () -> Flow<LiveAudioFrame>,
    private val muted: StateFlow<Boolean>,
) : LiveTransport {
    override val kind = LiveVoiceTransport.StreamingPipeline

    private enum class Signal { Tap, Voice, Question }

    private val signals = Channel<Signal>(Channel.CONFLATED)
    private val questions = Channel<Signal>(Channel.CONFLATED)
    private val ears = LiveEars(microphone, muted, speech)
    private val hearing = LiveHearing(snapshots, listening, muted)

    /** How often a question that waits has been listened to: each time over, it is again. */
    private val asked = MutableStateFlow(0)

    /** A tap at a question is for the question: it cancels no work, not now and not once it is answered. */
    override fun interrupt() {
        val now = snapshots.value
        if (now.voice.speaking || question(now) == null) signals.trySend(Signal.Tap)
    }

    override fun pause(on: Boolean) = speech.pause(on)

    override suspend fun quiet() = speech.hush(turn = true)

    override fun onMuteChanged(muted: Boolean) {
        if (muted) listening.stop()
    }

    override suspend fun run(events: LiveTransportEvents) = coroutineScope {
        val open = launch { ears.stayOpen(snapshots.map(::shares), events::onVoice) }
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
                    muted.value -> {
                        events.onPhase(LiveVoicePhase.Muted)
                        muted.first { !it }
                        null
                    }
                    else -> hearing.turn(events)
                }
            }
        } catch (failed: LiveFailed) {
            events.onError(failed.message.orEmpty())
        } finally {
            open.cancel()
            listening.stop()
            withContext(NonCancellable) { speech.hush(turn = true) }
            speech.hold(false)
            speech.pause(false)
        }
    }

    /** Follows the turn in hand until it is over and heard: what the user said meanwhile that is still to be sent, if anything. */
    private suspend fun follow(ended: Int, events: LiveTransportEvents): String? = coroutineScope {
        val since = System.nanoTime()
        listOf(signals, questions).forEach { while (it.tryReceive().isSuccess) { /* an earlier turn's */ } }
        events.onAssistantTranscript("")
        launch { mirror(since, events) }
        launch { awaitQuestions() }
        var watch = watch(events)
        val over = launch { awaitOver(ended) }
        var later: String? = null
        try {
            while (true) {
                val signal = select<Signal?> { over.onJoin { null }; signals.onReceive { it }; questions.onReceive { it } } ?: break
                val put = question(snapshots.value)
                val talked = snapshots.value.voice.speaking
                if (signal == Signal.Question && (put == null || talked)) continue
                if (signal == Signal.Tap && !talked && put != null) continue
                if (signal == Signal.Tap && !talked) {
                    // Nothing is said that a tap could cut short: it cancels, as the screen says it does.
                    speech.hush(turn = true)
                    assistant.stop()
                    return@coroutineScope null
                }
                if (signal == Signal.Tap) events.onCutIn()
                if (signal == Signal.Tap) speech.hush(turn = true) else if (signal == Signal.Voice) speech.hold(true)
                // Another app's recognizer, or one with a microphone of its own, needs this one closed.
                val shares = shares(snapshots.value)
                if (!shares) watch.cancelAndJoin()
                val said = if (signal == Signal.Question && put != null) hearing.answer(put, events) else hearing.over(shares, events)
                val state = snapshots.value.assistant
                val question = put?.takeIf { it.id == question(snapshots.value)?.id }
                val own = said != null && question?.echoedBy(said) == true
                val meant = if (own) SpokenOver.Nothing else SpokenOver.of(said, asked = question != null || asks(state))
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
                        val answer = question?.answeredBy(said.orEmpty())
                        when {
                            question != null && answer != null -> give(question, answer)
                            !state.running -> return@coroutineScope both(later, said)
                            question == null && hasWorked(state) -> later = both(later, said)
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
                asked.value++
            }
            snapshots.value.assistant.failure?.let { throw LiveFailed(it) }
            events.onTurnCompleted("", lastReply(snapshots.value.assistant))
            later
        } finally {
            speech.hold(false)
            speech.setVolume(DualStageBargeIn.FULL_VOLUME)
            coroutineContext.cancelChildren()
        }
    }

    /** Tells of a question once it can be answered: it waits, the microphone is open, and the voice has read it, or has not begun to. */
    private suspend fun awaitQuestions() =
        combine(snapshots.map { state -> question(state)?.id?.takeUnless { state.voice.ttsPlaybackActive } }.distinctUntilChanged(), muted, asked, ::Triple).collectLatest { (question, off, _) ->
            if (question == null || off) return@collectLatest
            delay(SPEECH_START_MILLIS)
            questions.trySend(Signal.Question)
        }

    /** Gives [answer] to [question], and waits until it has arrived. */
    private suspend fun give(question: Asked, answer: List<ICodeIntent>) {
        answer.forEach(assistant.answer)
        if (answer.isNotEmpty()) withTimeoutOrNull(STOP_MILLIS) { snapshots.first { question(it)?.id != question.id } }
    }

    /** Listens for someone talking over the assistant, and asks for their words. */
    private fun CoroutineScope.watch(events: LiveTransportEvents): Job =
        launch { ears.watch(heard = { hearing.busy }, events::onAecState) { signals.trySend(Signal.Voice) } }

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
            if (!hearing.busy) events.onPhase(phase)
        }
    }

    private suspend fun awaitOver(ended: Int) {
        withTimeoutOrNull(START_MILLIS) { snapshots.first { it.assistant.running || turnsEnded(it.assistant) > ended } }
            ?: throw LiveFailed("The assistant did not answer")
        snapshots.first { turnsEnded(it.assistant) > ended && !it.assistant.running }
        if (snapshots.value.assistant.failure != null) return
        // Its voice may only just be starting.
        withTimeoutOrNull(SPEECH_START_MILLIS) { snapshots.first { it.voice.ttsPlaybackActive } }
        snapshots.first { !it.voice.ttsPlaybackActive }
    }

    /** This phone's own recognizer listens through the same microphone. */
    private fun shares(state: ICodeSnapshot) = state.voice.serving(SpeechWay.Listening, phoneLanguage()).kind == SpeechProviderKind.Local

    /** The question an answer said here is for: not one of another chat. */
    private fun question(state: ICodeSnapshot): Asked? = Asked.of(state)?.takeIf { it.here }

    private fun phase(state: ICodeSnapshot) = when {
        state.voice.speaking -> LiveVoicePhase.Speaking
        question(state) != null && !state.voice.ttsPlaybackActive -> LiveVoicePhase.Listening
        else -> LiveVoicePhase.Thinking
    }

    private fun turnsEnded(state: AssistantState = snapshots.value.assistant): Int = state.ended?.number ?: 0

    /** It has put a question in so many words: "yes" is an answer. */
    private fun asks(state: AssistantState): Boolean =
        (assistantLive.value.live?.text?.ifBlank { null } ?: lastReply(state)).trimEnd().endsWith('?')

    /** It has used a tool this turn: there is work to lose, not only words. */
    private fun hasWorked(state: AssistantState): Boolean =
        state.messages.takeLastWhile { it !is AssistantMessage.User }.any { it is AssistantMessage.Reply && it.calls.isNotEmpty() }

    private fun both(first: String?, then: String?): String = listOfNotNull(first, then).joinToString(" ")

    private fun lastReply(state: AssistantState): String = (state.messages.lastOrNull() as? AssistantMessage.Reply)?.text.orEmpty()

    private companion object {
        const val TAG = "Voice"
        const val SPEECH_START_MILLIS = 400L
        const val START_MILLIS = 10_000L
        const val STOP_MILLIS = 5_000L
    }
}
