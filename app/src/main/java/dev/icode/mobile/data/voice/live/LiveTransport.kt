package dev.icode.mobile.data.voice.live

import dev.icode.mobile.domain.voice.LiveAudioRoute
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceTransport
import dev.icode.mobile.domain.voice.VoiceTurnSample

/** Events emitted by an active [LiveTransport] to [LiveVoiceCoordinator]. */
internal interface LiveTransportEvents {
    fun onPhase(phase: LiveVoicePhase)
    fun onAecState(active: Boolean)
    fun onUserTranscript(text: String, final: Boolean)
    fun onAssistantTranscript(text: String, final: Boolean)
    fun onTurnCompleted(userText: String, assistantText: String)
    fun onError(message: String)
    fun onAudioRoute(route: LiveAudioRoute) {}
    fun onMetricsSample(sample: VoiceTurnSample) {}
}

/**
 * One real-time voice transport session ([LiveVoiceTransport.OpenAiRealtime] or
 * [LiveVoiceTransport.StreamingPipeline]): stays open across turns, streams audio continuously,
 * and supports instant mid-sentence barge-in.
 */
internal interface LiveTransport {
    val kind: LiveVoiceTransport

    /** Runs the full continuous conversation loop until cancelled or fatal error. */
    suspend fun run(events: LiveTransportEvents)

    /** Explicit user interruption (manual barge-in): flushes active playback and returns to listening. */
    suspend fun interrupt()

    /** Notifies the transport when the user toggles mute while staying connected. */
    suspend fun onMuteChanged(muted: Boolean)
}

/** Lightweight bridge from [LiveVoiceCoordinator] to the assistant without coupling packages. */
internal class LiveAssistantBridge(
    val send: (String) -> Unit = {},
    val stop: () -> Unit = {},
    val recordExchange: (userText: String, assistantText: String) -> Unit = { _, _ -> },
)
