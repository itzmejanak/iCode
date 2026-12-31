package dev.icode.mobile.data.voice.live

import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceTransport

/** What an active [LiveTransport] tells [LiveVoiceCoordinator]. */
internal interface LiveTransportEvents {
    fun onPhase(phase: LiveVoicePhase)
    fun onAecState(active: Boolean)

    /** The user began to speak, or has not for a while. */
    fun onVoice(speaks: Boolean)
    fun onUserTranscript(text: String)
    fun onAssistantTranscript(text: String)
    fun onTurnCompleted(userText: String, assistantText: String)

    /** The user cut the assistant short while it talked. */
    fun onCutIn()
    fun onError(message: String)
}

/**
 * One live conversation ([LiveVoiceTransport]): it stays open across turns and listens while the
 * assistant speaks.
 */
internal interface LiveTransport {
    val kind: LiveVoiceTransport

    /** Runs the conversation until cancelled or a fatal error. */
    suspend fun run(events: LiveTransportEvents)

    /** The user tapped: the assistant stops talking and listens. */
    fun interrupt()

    /** Another app needs the sound, or no longer does: the voice waits, or goes on. */
    fun pause(on: Boolean)

    /** The sound is gone for good, or would come out where it should not: the voice stops, the work goes on. */
    suspend fun quiet()

    /** The microphone is closed, by the user or for a phone call, or no longer, while staying connected. */
    fun onMuteChanged(muted: Boolean)
}

/** The assistant, as a live conversation reaches it. */
internal class LiveAssistantBridge(
    val send: (String) -> Unit = {},
    val stop: () -> Unit = {},
    /** An answer to a question that waits ([dev.icode.mobile.domain.Asked]). */
    val answer: (ICodeIntent) -> Unit = {},
    val recordExchange: (userText: String, assistantText: String) -> Unit = { _, _ -> },
)

/** The user's words, as a live conversation asks for them; what is heard comes in the snapshot. */
internal class LiveListening(
    /** Listens once; with `lead`, what was heard just before counts too, where the listener shares the microphone. */
    val start: (lead: Boolean) -> Unit,
    val stop: () -> Unit,
)

/** The assistant's voice, as a live conversation handles it. */
internal interface LiveSpeech {
    /** How loud it is right now. */
    val rms: Float

    fun setVolume(gain: Float)

    /** Pauses it where it is while the user may be talking, or lets it go on. */
    fun hold(on: Boolean)

    /** Pauses it while another app has the sound, or lets it go on. */
    fun pause(on: Boolean)

    /** Silences it, and what it had left to say goes; with [turn], so does what this turn says from now on. */
    suspend fun hush(turn: Boolean)
}
