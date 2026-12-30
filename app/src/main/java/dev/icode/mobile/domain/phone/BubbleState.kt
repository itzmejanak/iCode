package dev.icode.mobile.domain.phone

import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceState

/**
 * What the pear over other apps shows, one at a time (docs/pear-assistant-plan.md). Each is a state of
 * `assets/pear/pear.json` by its name. One that [goesOn] keeps moving; the others come to rest. One that
 * comes [atOnce] does not wait for the state before it to have been seen.
 */
enum class BubbleState(private val words: String = "iCode assistant", val goesOn: Boolean = false, private val atOnce: Boolean = false) {
    /** Nothing going on. */
    Idle(atOnce = true),

    /** Just turned on. */
    Hello(atOnce = true),

    /** The microphone hears the user. */
    Listening("Listening, tap to open", goesOn = true),

    /** A turn works, not on the phone. */
    Thinking("Assistant thinking", goesOn = true),

    /** A command runs, the assistant's or a coding agent's. */
    Working("Assistant running a command", goesOn = true),

    /** A turn acts on the phone; with the key it presses. */
    Acting("Assistant acting on the phone, tap to look in", goesOn = true),

    /** An answer is read aloud. */
    Speaking("Reading aloud, tap to stop", goesOn = true),

    /** A question waits for the user. */
    Asking(atOnce = true),

    /** A turn finished while the user was elsewhere. */
    Done("Assistant finished"),

    /** A turn failed while the user was elsewhere. */
    Error("Assistant stopped with an error, tap to see why", atOnce = true),

    /** At rest, half behind the left or right edge. */
    Tucked,

    /** At rest at the bottom, looking over the edge. */
    Low,

    /** A finger is on it. */
    Pressed(atOnce = true),
    ;

    companion object {
        /** Long enough to be seen: quick steps do not flicker. */
        private const val SEEN_MILLIS = 600L

        /**
         * What goes on, the first of these that does: the microphone is open, an answer is read, a turn acts on the
         * phone, a command runs, a turn thinks. A live talk that is muted or cut off hides none of it, nor does a voice
         * that is ready to read while the turn still works; once that is over, reading is all that is left.
         */
        fun of(assistant: AssistantState, voice: VoiceState): BubbleState {
            val turn = assistant.turn
            val live = voice.live.phase.takeIf { voice.live.active }
            return when {
                if (live != null) live == LiveVoicePhase.Listening || live == LiveVoicePhase.Connecting else voice.listening(VoiceFrom.Bubble) -> Listening
                if (live != null) live == LiveVoicePhase.Speaking else voice.speaking || voice.ttsActive && turn == null -> Speaking
                turn?.onPhone == true -> Acting
                turn != null && turn.calls.values.any { it.kind == AssistantToolKind.Command } -> Working
                turn != null || live == LiveVoicePhase.Thinking -> Thinking
                else -> Idle
            }
        }

        /**
         * The one state shown: a finger on it, then a question, then what is [going] on, then what just happened
         * ([moment]: [Error], [Done] or [Hello]), and then how it rests.
         */
        fun shown(going: BubbleState, asking: Boolean, finger: Boolean, moment: BubbleState?, resting: BubbleState?): BubbleState = when {
            finger -> Pressed
            asking -> Asking
            going != Idle -> going
            else -> moment ?: resting ?: Idle
        }

        /** A command began and ended before it could be seen: [commands] so far, [seen] of them. It shows for its moment all the same. */
        fun missed(commands: Int, seen: Int, wanted: BubbleState): Boolean = commands > seen && wanted == Thinking

        /** How long, in ms, [now] still stays before [next] shows, when it has been [shownFor] so long. */
        fun wait(now: BubbleState, shownFor: Long, next: BubbleState): Long =
            if (next.atOnce || now == Pressed) 0 else (SEEN_MILLIS - shownFor).coerceAtLeast(0)

        /** What a screen reader says of it. */
        fun words(going: BubbleState, asking: Boolean, moment: BubbleState?): String =
            shown(going, asking = false, finger = false, moment, resting = null).words + if (asking) ", a question waits" else ""
    }
}
