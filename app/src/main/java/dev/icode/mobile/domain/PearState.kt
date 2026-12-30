package dev.icode.mobile.domain

import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceState

/**
 * What the assistant's pear shows, one at a time, wherever it is (docs/design-and-navigation.md). Each is a state of
 * `assets/pear/pear.json` by its name. One that [goesOn] keeps moving; the others come to rest. One that comes
 * [atOnce] does not wait for the state before it to have been seen. What only just happened [lasts] so many ms;
 * without such a time it stays until the user looks.
 */
enum class PearState(private val words: String = "iCode assistant", val goesOn: Boolean = false, private val atOnce: Boolean = false, val lasts: Long? = null) {
    /** Nothing going on. */
    Idle(atOnce = true),

    /** Just turned on: it waves four times. */
    Hello(atOnce = true, lasts = 2_800),

    /** Live voice opens: nothing is heard yet. */
    Connecting("Live voice is connecting", goesOn = true),

    /** The microphone hears the user. */
    Listening("Listening, tap to open", goesOn = true),

    /** A turn works, not on the phone. */
    Thinking("Assistant thinking", goesOn = true),

    /** A turn waits to try again: the model is busy, a limit is reached or the connection broke. */
    Sleepy("Assistant waiting to try again", goesOn = true),

    /** A command runs, the assistant's or a coding agent's. */
    Working("Assistant running a command", goesOn = true),

    /** A turn acts on the phone; with the key it presses. */
    Acting("Assistant acting on the phone, tap to look in", goesOn = true),

    /** An answer is read aloud. */
    Speaking("Reading aloud, tap to stop", goesOn = true),

    /** Live voice is on and its microphone off. */
    Muted("Live voice is on, microphone off"),

    /** A question waits for the user. */
    Asking(atOnce = true),

    /** The user stopped it, or cut in while it talked. */
    Surprised(atOnce = true, lasts = 1_000),

    /** It listened, and no word came. */
    Confused(atOnce = true, lasts = 2_000),

    /** A turn finished where the user did not see it. */
    Done("Assistant finished", lasts = 5_000),

    /** As [Done], after a long job. */
    Celebrating("Assistant finished a long job", lasts = 5_000),

    /** A turn, or live voice, failed. */
    Error("Assistant stopped with an error, tap to see why", atOnce = true),

    /** A turn failed, and there is no internet. */
    Sad("Assistant stopped, there is no internet, tap to see why"),

    /** The assistant has just been set up. */
    Excited(lasts = 3_000),

    /** A new chat, still empty. */
    Happy,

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

        /** A job of this length is worth a feast. */
        private const val LONG_JOB_MILLIS = 5 * 60_000L

        /**
         * What goes on, the first of these that does: live voice opens, the microphone is open, an answer is read, a turn
         * acts on the phone, a command runs, a turn waits to try again, one thinks. A live talk that is muted or cut off
         * hides none of it, nor does a voice that is ready to read while the turn still works; once that is over, reading
         * is all that is left. While a turn waits and nothing of it runs, it does not act either. It hears by its own [ear]: the
         * floating pear's microphone, or the chat page's.
         */
        fun of(assistant: AssistantState, voice: VoiceState, ear: VoiceFrom = VoiceFrom.Bubble): PearState {
            val turn = assistant.turn
            val live = voice.live.phase.takeIf { voice.live.active }
            val waits = turn?.waiting == true && turn.calls.isEmpty()
            return when {
                live == LiveVoicePhase.Connecting -> Connecting
                if (live != null) live == LiveVoicePhase.Listening else voice.listening(ear) -> Listening
                if (live != null) live == LiveVoicePhase.Speaking else voice.speaking || voice.ttsActive && turn == null -> Speaking
                turn?.onPhone == true && !waits -> Acting
                turn != null && turn.calls.values.any { it.kind == AssistantToolKind.Command } -> Working
                turn?.waiting == true -> Sleepy
                turn != null || live == LiveVoicePhase.Thinking -> Thinking
                live == LiveVoicePhase.Muted -> Muted
                live == LiveVoicePhase.Error -> Error
                else -> Idle
            }
        }

        /** How a turn's [end] shows; one the user stopped has nothing more to say. */
        fun of(end: AssistantTurnEnd): PearState? = when {
            end.stopped -> null
            end.failed -> if (end.offline) Sad else Error
            else -> if (end.took >= LONG_JOB_MILLIS) Celebrating else Done
        }

        /**
         * The one state shown: a finger on it, then what startled it ([flash]: [Surprised] or [Confused]), then a
         * question, then what is [going] on, then what just happened ([moment]: how a turn ended, [Excited], [Hello] or
         * [Happy]), and then how it rests.
         */
        fun shown(going: PearState, asking: Boolean, finger: Boolean, flash: PearState?, moment: PearState?, resting: PearState?): PearState = when {
            finger -> Pressed
            flash != null -> flash
            asking -> Asking
            going != Idle -> going
            else -> moment ?: resting ?: Idle
        }

        /** A command began and ended before it could be seen: [commands] so far, [seen] of them. It shows for its moment all the same. */
        fun missed(commands: Int, seen: Int, wanted: PearState): Boolean = commands > seen && wanted == Thinking

        /** How long, in ms, [now] still stays before [next] shows, when it has been [shownFor] so long. */
        fun wait(now: PearState, shownFor: Long, next: PearState): Long =
            if (next.atOnce || now == Pressed) 0 else (SEEN_MILLIS - shownFor).coerceAtLeast(0)

        /** What a screen reader says of it: what goes on, not what startled it. */
        fun words(going: PearState, asking: Boolean, moment: PearState?): String =
            shown(going, asking = false, finger = false, flash = null, moment, resting = null).words + if (asking) ", a question waits" else ""
    }
}
