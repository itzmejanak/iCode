package dev.icode.mobile.data.voice.live

import dev.icode.mobile.domain.voice.LiveVoicePhase

/**
 * What another app plays during a live conversation, as a video the user began (docs/voice-and-phone-control.md). It goes
 * on, and so does the conversation: it is only made [quieter] for as long as the user or the assistant talks. The phone's
 * echo canceller keeps it out of what the microphone hears.
 */
internal class OtherSound(private val quieter: (Boolean) -> Unit) {
    private var plays = false
    private var phase = LiveVoicePhase.Idle
    private var words = false
    private var lowered = false

    /** Another app took the sound; or, false, the conversation has it for itself again. */
    @Synchronized
    fun plays(on: Boolean) {
        plays = on
        settle()
    }

    @Synchronized
    fun phase(now: LiveVoicePhase) {
        phase = now
        settle()
    }

    /** What the user has said so far: a noise without a word lowers nothing. */
    @Synchronized
    fun words(said: String) {
        words = said.isNotBlank()
        settle()
    }

    private fun settle() {
        val talks = phase == LiveVoicePhase.Speaking || (phase == LiveVoicePhase.Listening && words)
        val now = plays && talks
        if (now == lowered) return
        lowered = now
        quieter(now)
    }
}
