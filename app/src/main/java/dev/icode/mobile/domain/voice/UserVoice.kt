package dev.icode.mobile.domain.voice

/**
 * Whether the user speaks right now, told from the 32 ms audio frames of a microphone that does not hear the phone
 * itself. A click or a stray frame is not a voice, and a pause inside a sentence does not end it.
 */
class UserVoice {
    var speaks = false
        private set

    private var streak = 0
    private var quiet = 0

    /** The next frame, by how much it sounds like speech; true when [speaks] has changed with it. */
    fun hears(speech: Float): Boolean {
        val before = speaks
        if (speech >= SPEECH) {
            streak++
            quiet = 0
            if (streak >= BEGINS) speaks = true
        } else {
            streak = (streak - 1).coerceAtLeast(0)
            quiet++
            if (quiet >= ENDS) speaks = false
        }
        return speaks != before
    }

    private companion object {
        const val SPEECH = 0.5f

        /** About 130 ms. */
        const val BEGINS = 4

        /** About 3 s: longer than the longest pause a turn waits through ([TurnEndRules.LONG_SILENCE_MS]). */
        const val ENDS = 94
    }
}
