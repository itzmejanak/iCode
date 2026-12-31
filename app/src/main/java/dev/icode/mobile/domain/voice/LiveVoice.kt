package dev.icode.mobile.domain.voice

/** Lifecycle phase of a continuous real-time voice conversation session (Issue #67). */
enum class LiveVoicePhase {
    /** No real-time voice session is active. */
    Idle,

    /** Opening microphone, echo canceller, and realtime transport. */
    Connecting,

    /** The microphone is open and hears the user, but nobody talks. */
    Awaiting,

    /** The user speaks. */
    Listening,

    /** User utterance completed; assistant is reasoning or invoking tools. */
    Thinking,

    /** Assistant is speaking aloud while barge-in interruption remains armed. */
    Speaking,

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

/** Snapshot of an active or idle real-time voice conversation session (Issue #67). */
data class LiveVoiceState(
    val phase: LiveVoicePhase = LiveVoicePhase.Idle,
    val transport: LiveVoiceTransport? = null,
    /** Where the live session was launched from (floating bubble or in-app chat). */
    val from: VoiceFrom? = null,
    /** True while the user manually muted the microphone without ending the session. */
    val muted: Boolean = false,
    /** True when hardware acoustic echo cancellation is active for hands-free voice barge-in. */
    val bargeInReady: Boolean = false,
    /** Human-readable error or refusal when [phase] is [LiveVoicePhase.Error]. */
    val error: String? = null,
) {
    val active: Boolean get() = phase != LiveVoicePhase.Idle

    val canInterrupt: Boolean get() = phase == LiveVoicePhase.Speaking || phase == LiveVoicePhase.Thinking
}

/** What is being said in a live conversation, word by word: kept off the app's snapshot, which a word must not rebuild. */
data class LiveTranscript(val user: String = "", val assistant: String = "")
