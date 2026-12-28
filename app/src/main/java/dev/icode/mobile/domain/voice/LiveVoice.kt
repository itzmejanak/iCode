package dev.icode.mobile.domain.voice

/** Lifecycle phase of a continuous real-time voice conversation session (Issue #67). */
enum class LiveVoicePhase {
    /** No real-time voice session is active. */
    Idle,

    /** Opening microphone, echo canceller, and realtime transport. */
    Connecting,

    /** Microphone is live and continuously listening for speech. */
    Listening,

    /** User utterance completed; assistant is reasoning or invoking tools. */
    Thinking,

    /** Assistant is speaking aloud while barge-in interruption remains armed. */
    Speaking,

    /** User interrupted mid-sentence; output flushed and switching back to listening. */
    Interrupted,

    /** Microphone is muted by the user while the live session stays connected. */
    Muted,

    /** Recoverable connection or audio failure shown in the live shell. */
    Error,
}

/** Underlying real-time audio transport backing a live voice session. */
enum class LiveVoiceTransport(val label: String) {
    /** Native bidirectional OpenAI Realtime WebSocket (24 kHz PCM in/out + server VAD). */
    OpenAiRealtime("OpenAI Realtime"),

    /** Universal hands-free streaming loop (any STT + assistant LLM/tools + streaming TTS + AEC barge-in). */
    StreamingPipeline("Live Voice"),
}

/** Active Android audio route during a live voice session (#80). */
enum class LiveAudioRoute(val label: String) {
    Speaker("Speaker"),
    Earpiece("Earpiece"),
    WiredHeadset("Headset"),
    Bluetooth("Bluetooth"),
}

/** Snapshot of an active or idle real-time voice conversation session (Issue #67). */
data class LiveVoiceState(
    val phase: LiveVoicePhase = LiveVoicePhase.Idle,
    val transport: LiveVoiceTransport? = null,
    /** Where the live session was launched from (floating bubble or in-app chat). */
    val from: VoiceFrom? = null,
    /** Partial or final transcript of what the user is saying in the current turn. */
    val userTranscript: String = "",
    /** Partial or final transcript of what the assistant is saying in the current turn. */
    val assistantTranscript: String = "",
    /** True while the user manually muted the microphone without ending the session. */
    val muted: Boolean = false,
    /** True when hardware acoustic echo cancellation is active for hands-free voice barge-in. */
    val bargeInReady: Boolean = false,
    /** Human-readable error or refusal when [phase] is [LiveVoicePhase.Error]. */
    val error: String? = null,
    /** Completed conversational turns in this live session. */
    val turns: Int = 0,
    /** Currently selected audio output route during live voice (#80). */
    val audioRoute: LiveAudioRoute = LiveAudioRoute.Speaker,
    /** Monotonic turn identifier for rejecting stale events across interruptions (#80). */
    val turnId: Long = 0L,
) {
    val active: Boolean get() = phase != LiveVoicePhase.Idle

    val canInterrupt: Boolean get() = phase == LiveVoicePhase.Speaking || phase == LiveVoicePhase.Thinking
}
