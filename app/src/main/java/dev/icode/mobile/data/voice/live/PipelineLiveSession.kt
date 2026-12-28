package dev.icode.mobile.data.voice.live

import dev.icode.mobile.data.voice.speech.SpeechMicrophone
import dev.icode.mobile.domain.AssistantLiveState
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.voice.BargeInAction
import dev.icode.mobile.domain.voice.DualStageBargeIn
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceTransport
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceTurnSample
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Universal continuous real-time voice conversation transport (Issue #67): works with ANY STT,
 * LLM (including full tool calling and phone control), and TTS provider configured in iCode.
 *
 * Keeps one open session across turns without push-to-talk, streams partial transcripts live,
 * and arms a hardware-AEC-gated [BargeInDetector] during playback so speaking mid-sentence
 * immediately flushes TTS and transitions cleanly into capturing the user's interruption.
 */
internal class PipelineLiveSession(
    private val snapshots: StateFlow<ICodeSnapshot>,
    /** Streaming text arrives here, off [snapshots], so a token never rebuilds the whole app state. */
    private val assistantLive: StateFlow<AssistantLiveState>,
    private val from: VoiceFrom,
    private val startHearing: () -> Unit,
    private val stopHearing: () -> Unit,
    private val sendAssistant: (String) -> Unit,
    private val stopAssistant: () -> Unit,
    private val hushSpeechAndWait: suspend () -> Boolean,
    private val bargeInAudio: LiveAudioSource,
    private val muted: () -> Boolean,
    private val onLevel: (Float) -> Unit = {},
    private val bargeInFrames: (() -> Flow<LiveAudioFrame>)? = null,
    private val playbackLevel: () -> Float = { 0f },
    private val setPlaybackVolume: (Float) -> Unit = {},
) : LiveTransport {
    override val kind = LiveVoiceTransport.StreamingPipeline

    private val interrupts = Channel<Unit>(Channel.CONFLATED)
    private val muteUpdates = Channel<Boolean>(Channel.CONFLATED)
    private var turnCounter = 0L

    override suspend fun interrupt() {
        interrupts.trySend(Unit)
    }

    override suspend fun onMuteChanged(muted: Boolean) {
        muteUpdates.trySend(muted)
        if (muted) stopHearing()
    }

    override suspend fun run(events: LiveTransportEvents) = coroutineScope {
        try {
            while (isActive) {
                if (muted()) {
                    stopHearing()
                    events.onPhase(LiveVoicePhase.Muted)
                    awaitUnmute()
                    continue
                }
                val utterance = listenTurn(events) ?: continue
                if (utterance.error != null) {
                    events.onError(utterance.error)
                    return@coroutineScope
                }
                val words = utterance.text ?: continue
                if (!runResponseTurn(words, events)) return@coroutineScope
            }
        } finally {
            stopHearing()
            hushSpeechAndWait()
        }
    }

    private suspend fun awaitUnmute() {
        while (muted()) {
            val next = muteUpdates.receive()
            if (!next) return
        }
    }

    private suspend fun listenTurn(events: LiveTransportEvents): ListenResult? {
        drainInterrupts()
        events.onUserTranscript("", final = false)
        events.onPhase(LiveVoicePhase.Listening)
        val beforeId = snapshots.value.voice.heard?.id ?: 0L
        startHearing()

        var seenText = ""
        while (true) {
            if (muted()) {
                stopHearing()
                return null
            }
            val heard = snapshots.first { snap ->
                muted() ||
                    snap.voice.heard?.let { h ->
                        h.from == from && h.id != beforeId && (h.final || h.text != seenText)
                    } == true
            }.voice.heard

            if (muted()) {
                stopHearing()
                return null
            }
            if (heard == null || heard.id == beforeId || heard.from != from) continue
            if (heard.text != seenText) {
                seenText = heard.text
                events.onUserTranscript(seenText, final = false)
            }
            if (!heard.final) continue

            val sent = heard.sent
            if (sent != null) {
                events.onUserTranscript(sent, final = true)
                return ListenResult(text = sent)
            }
            val problem = heard.problem
            if (problem == null || problem.equals("Nothing was heard", ignoreCase = true)) {
                delay(SILENCE_RETRY_MILLIS)
                return null
            }
            return ListenResult(error = problem)
        }
    }

    private suspend fun runResponseTurn(words: String, events: LiveTransportEvents): Boolean = coroutineScope {
        drainInterrupts()
        events.onAssistantTranscript("", final = false)
        events.onPhase(LiveVoicePhase.Thinking)

        val turnId = ++turnCounter
        val speechEndNanos = System.nanoTime()
        var firstTokenNanos = 0L
        var firstAudioNanos = 0L
        var bargeInDetectNanos = 0L
        val endedBefore = snapshots.value.assistant.ended?.number ?: 0
        val repliesBefore = snapshots.value.assistant.messages.count { it is AssistantMessage.Reply }
        sendAssistant(words)

        var sawPlayback = false
        var lastLive = ""
        var bargeInJob: Job? = null
        var interrupted = false

        val liveObserver = launch {
            assistantLive.collect { liveState ->
                val liveText = liveState.live?.text.orEmpty()
                if (liveText.isNotBlank() && liveText != lastLive) {
                    if (firstTokenNanos == 0L) firstTokenNanos = System.nanoTime()
                    lastLive = liveText
                    events.onAssistantTranscript(liveText, final = false)
                }
            }
        }
        val observer = launch {
            snapshots.collect { snap ->
                if (snap.voice.ttsPlaybackActive && !sawPlayback) {
                    sawPlayback = true
                    if (firstAudioNanos == 0L) firstAudioNanos = System.nanoTime()
                    events.onPhase(LiveVoicePhase.Speaking)
                    if (bargeInJob == null) bargeInJob = launchBargeInWatcher(events) { if (bargeInDetectNanos == 0L) bargeInDetectNanos = System.nanoTime() }
                }
            }
        }

        try {
            interrupted = awaitTurnOrInterrupt(endedBefore)
            if (!interrupted && snapshots.value.assistant.failure != null) {
                events.onMetricsSample(sampleOf(turnId, speechEndNanos, firstTokenNanos, firstAudioNanos, null, false))
                events.onError(snapshots.value.assistant.failure.orEmpty())
                return@coroutineScope false
            }
            if (!interrupted && !sawPlayback) {
                val arrived = withTimeoutOrNull(SPEECH_START_GRACE_MILLIS) {
                    select {
                        interrupts.onReceive { true }
                        launch { snapshots.first { it.voice.ttsPlaybackActive } }.onJoin { false }
                    }
                }
                if (arrived == true) interrupted = true
                if (snapshots.value.voice.ttsPlaybackActive) {
                    sawPlayback = true
                    if (firstAudioNanos == 0L) firstAudioNanos = System.nanoTime()
                }
            }
            if (!interrupted && sawPlayback) interrupted = awaitPlaybackEndOrInterrupt()
        } finally {
            bargeInJob?.cancel(); liveObserver.cancel(); observer.cancel()
        }

        if (interrupted) {
            val stopStart = if (bargeInDetectNanos > 0L) bargeInDetectNanos else System.nanoTime()
            events.onPhase(LiveVoicePhase.Interrupted)
            hushSpeechAndWait()
            val bargeInStopMs = (System.nanoTime() - stopStart) / 1_000_000L
            if (snapshots.value.assistant.running) stopAssistant()
            events.onMetricsSample(sampleOf(turnId, speechEndNanos, firstTokenNanos, firstAudioNanos, bargeInStopMs, true))
            delay(BARGE_IN_SETTLE_MILLIS)
            return@coroutineScope true
        }

        val replies = snapshots.value.assistant.messages.filterIsInstance<AssistantMessage.Reply>()
        val reply = if (replies.size > repliesBefore) replies.last().text else ""
        if (reply.isNotBlank()) events.onAssistantTranscript(reply, final = true)
        events.onMetricsSample(sampleOf(turnId, speechEndNanos, firstTokenNanos, firstAudioNanos, null, false))
        events.onTurnCompleted(words, reply)
        delay(POST_SPEECH_SETTLE_MILLIS)
        true
    }

    private fun sampleOf(turnId: Long, speechEndNs: Long, firstTokenNs: Long, firstAudioNs: Long, bargeInStopMs: Long?, interrupted: Boolean): VoiceTurnSample =
        VoiceTurnSample(
            turnId = turnId,
            llmTtftMs = if (firstTokenNs > 0L) (firstTokenNs - speechEndNs) / 1_000_000L else null,
            ttsFirstAudioMs = if (firstAudioNs > 0L && firstTokenNs in 1..firstAudioNs) (firstAudioNs - firstTokenNs) / 1_000_000L else null,
            speechEndToFirstAudioMs = if (firstAudioNs > 0L) (firstAudioNs - speechEndNs) / 1_000_000L else null,
            bargeInStopMs = bargeInStopMs,
            interrupted = interrupted,
        )

    private fun CoroutineScope.launchBargeInWatcher(events: LiveTransportEvents, onDetected: () -> Unit): Job = launch {
        val frameSource = bargeInFrames
        if (frameSource != null) {
            val bargeIn = DualStageBargeIn()
            try {
                frameSource().catch { failure -> if (failure is CancellationException) throw failure; events.onAecState(false) }.collect { frame ->
                    events.onAecState(frame.aecActive)
                    if (muted()) return@collect
                    onLevel(frame.level)
                    when (bargeIn.observe(frame.vadProb, frame.rms, playbackLevel(), frame.aecActive)) {
                        BargeInAction.Duck -> setPlaybackVolume(DualStageBargeIn.DUCK_VOLUME)
                        BargeInAction.RestoreVolume -> setPlaybackVolume(DualStageBargeIn.FULL_VOLUME)
                        BargeInAction.Interrupt -> { onDetected(); interrupts.trySend(Unit) }
                        BargeInAction.None -> Unit
                    }
                }
            } finally { setPlaybackVolume(DualStageBargeIn.FULL_VOLUME) }
            return@launch
        }
        val detector = BargeInDetector()
        var aecActive = false
        bargeInAudio.frames(BARGE_IN_RATE, onAec = { aecActive = it; events.onAecState(it) })
            .catch { failure -> if (failure is CancellationException) throw failure; events.onAecState(false) }
            .collect { pcm ->
                // Only allow automatic voice barge-in when hardware AEC is active so playback never triggers itself (#68).
                if (!aecActive || muted()) return@collect
                val level = SpeechMicrophone.pcmLevel(pcm)
                onLevel(level)
                if (detector.observe(level)) { onDetected(); interrupts.trySend(Unit) }
            }
    }

    private suspend fun awaitTurnOrInterrupt(endedBefore: Int): Boolean = coroutineScope {
        val waitTurn = launch { snapshots.first { ((it.assistant.ended?.number ?: 0) > endedBefore && it.assistant.turn == null) || it.assistant.failure != null } }
        try {
            select { interrupts.onReceive { true }; waitTurn.onJoin { false } }
        } finally { waitTurn.cancel() }
    }

    private suspend fun awaitPlaybackEndOrInterrupt(): Boolean = coroutineScope {
        val waitQuiet = launch { snapshots.first { !it.voice.ttsPlaybackActive } }
        try {
            select { interrupts.onReceive { true }; waitQuiet.onJoin { false } }
        } finally { waitQuiet.cancel() }
    }

    private fun drainInterrupts() {
        while (interrupts.tryReceive().isSuccess) { /* clear stale signals */ }
    }

    private data class ListenResult(val text: String? = null, val error: String? = null)

    private companion object {
        const val BARGE_IN_RATE = 16_000
        const val SILENCE_RETRY_MILLIS = 300L
        const val SPEECH_START_GRACE_MILLIS = 400L
        const val BARGE_IN_SETTLE_MILLIS = 120L
        const val POST_SPEECH_SETTLE_MILLIS = 180L
    }
}
