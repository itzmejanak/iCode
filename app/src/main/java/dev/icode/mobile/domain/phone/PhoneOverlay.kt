package dev.icode.mobile.domain.phone

import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.McpQuestion
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceState

/**
 * What iCode shows over other apps (docs/voice-and-phone-control.md): one bubble while phone control
 * is on and the user has not put it away — never over iCode itself — and the glow while a turn acts on
 * the phone, dimmed while it waits on the user, or on the user looking at the floating panel. Put away,
 * the bubble takes the glow with it.
 */
data class PhoneOverlay(
    val bubble: Boolean,
    val glow: Glow,
    /** What the bubble shows ([Look]). */
    val look: Look,
    /** A turn runs: Stop is offered, and dragging the bubble away stops it. */
    val working: Boolean,
    /** A question waits for the user: a dot on the bubble, and the question on its card. */
    val asking: Boolean,
    /** What the turn is doing now, in its own words. */
    val step: String?,
    /** An MCP server asks the user mid-call: answered in iCode, where its form is. */
    val question: McpQuestion? = null,
    /** The model's questions wait in the chat the panel sends to: what it sends is the reply. */
    val replying: Boolean = false,
    /** Continuous real-time voice conversation mode is active (#67). */
    val liveVoice: Boolean = false,
) {
    enum class Glow { Off, On, Dim }

    /**
     * The bubble's states (owner's design, 2026-11-03). The agent's activity shows before the
     * microphone's, so listening never hides that it works.
     */
    enum class Look {
        /** Nothing going on: the iCode mark, tucked at the edge after a while. */
        Idle,

        /** The microphone hears the user: a waveform in a ring. */
        Listening,

        /** A turn works, not on the phone: a ring turns round the mark. */
        Thinking,

        /** A turn acts on the phone: the glow is on, and a ring turns round a pointer. */
        Acting,

        /** An answer is read aloud: a waveform; a tap stops it. */
        Speaking,
    }

    companion object {
        /** [looking]: the user opened the panel while the turn works on the phone, which waits. [question]: an MCP server asks the user. */
        fun of(assistant: AssistantState, voice: VoiceState, access: PhoneAccess, iCodeOnScreen: Boolean, looking: Boolean, question: McpQuestion? = null, agentAsking: Boolean = false, agentWorking: Boolean = false): PhoneOverlay {
            val turn = assistant.turn
            val working = turn != null || agentWorking
            val asking = assistant.asking || agentAsking || (working && question != null)
            val glow = when {
                !access.bubble || turn?.onPhone != true -> Glow.Off
                asking || looking -> Glow.Dim
                else -> Glow.On
            }
            val live = voice.live
            val look = when {
                live.active -> when (live.phase) {
                    LiveVoicePhase.Speaking -> Look.Speaking
                    LiveVoicePhase.Thinking -> if (turn?.onPhone == true) Look.Acting else Look.Thinking
                    LiveVoicePhase.Listening, LiveVoicePhase.Interrupted, LiveVoicePhase.Connecting -> Look.Listening
                    LiveVoicePhase.Muted, LiveVoicePhase.Error, LiveVoicePhase.Idle -> Look.Idle
                }
                voice.listening(VoiceFrom.Bubble) -> Look.Listening
                voice.playbackActive -> Look.Speaking
                turn?.onPhone == true -> Look.Acting
                working -> Look.Thinking
                else -> Look.Idle
            }
            return PhoneOverlay(
                bubble = access.bubble && !iCodeOnScreen, glow = glow, look = look, working = working, asking = asking, step = turn?.step,
                question = question, replying = assistant.replying, liveVoice = live.active,
            )
        }
    }
}
