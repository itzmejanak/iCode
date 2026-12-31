package dev.icode.mobile.data.voice.live

import dev.icode.mobile.domain.voice.LiveVoicePhase

/**
 * What another app plays during a live conversation, as a video the user began (docs/voice-and-phone-control.md). It goes
 * on, and so does the conversation: it is only made [quieter] for as long as the user or the assistant talks. While nobody
 * does, it plays as loud as it did.
 */
internal class OtherSound(private val clock: () -> Long = { System.nanoTime() / 1_000_000L }, private val quieter: (Boolean) -> Unit) {
    /** Another app has the sound. */
    @Volatile var plays = false
        private set
    private var phase = LiveVoicePhase.Idle
    private var speaks = false
    private var lowered = false
    private var loweredAt = 0L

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

    /** The user began to speak, or has not for a while: the assistant's work is no reason not to hear them. */
    @Synchronized
    fun voice(speaks: Boolean) {
        this.speaks = speaks
        settle()
    }

    /**
     * What was made quieter took the sound back, as the next video does: it is asked again. An app that takes it back
     * at once each time is left alone until the conversation moves on.
     */
    @Synchronized
    fun louder() {
        if (!lowered) return
        lowered = false
        if (clock() - loweredAt > AT_ONCE_MILLIS) settle()
    }

    private fun settle() {
        val now = plays && (speaks || phase == LiveVoicePhase.Listening || phase == LiveVoicePhase.Speaking)
        if (now == lowered) return
        lowered = now
        if (now) loweredAt = clock()
        quieter(now)
    }

    private companion object {
        const val AT_ONCE_MILLIS = 2_000L
    }
}
