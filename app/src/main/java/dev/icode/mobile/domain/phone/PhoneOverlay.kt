package dev.icode.mobile.domain.phone

import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.McpQuestion
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.voice.VoiceState

/**
 * What floats over the screen (docs/voice-and-phone-control.md): one bubble, unless the user has put it
 * away or the page under it is not one to float on ([PearGround]), and the glow while a turn acts on the
 * phone; it is off while the turn waits on the user, or on the user looking at the floating panel. Put away,
 * the bubble takes the glow with it.
 */
data class PhoneOverlay(
    val bubble: Boolean,
    val glow: Glow,
    /** What goes on: the bubble shows it, or that a question waits ([PearState.shown]). */
    val look: PearState,
    /** A turn runs: Stop is offered, and dragging the bubble away stops it. */
    val working: Boolean,
    /** A question waits for the user ([dev.icode.mobile.domain.Asked]): the bubble says so. */
    val asking: Boolean,
    /** What the turn is doing now, in its own words. */
    val step: String?,
    /** That [step], while a call does it or it says what is waited for; null while the model only thinks. */
    val doing: String? = null,
    /** How many commands it has begun ([PearState.missed]). */
    val commands: Int = 0,
    /** An MCP server asks the user mid-call: answered in iCode, where its form is. */
    val question: McpQuestion? = null,
    /** The model's questions wait in the chat the panel sends to: what it sends is the reply. */
    val replying: Boolean = false,
    /** Continuous real-time voice conversation mode is active (#67). */
    val liveVoice: Boolean = false,
) {
    enum class Glow { Off, On }

    companion object {
        /** What [now] shows, on [ground]. */
        fun of(now: ICodeSnapshot, ground: PearGround, looking: Boolean): PhoneOverlay = of(
            now.assistant, now.voice, now.phone, ground, looking, now.mcp.question,
            agentAsking = now.codingAgents.pendingActions.isNotEmpty(), agentWorking = now.codingAgents.runningCommands.isNotEmpty(),
        )

        /** [looking]: the user opened the panel while the turn works on the phone, which waits. [question]: an MCP server asks the user. */
        fun of(assistant: AssistantState, voice: VoiceState, access: PhoneAccess, ground: PearGround, looking: Boolean, question: McpQuestion? = null, agentAsking: Boolean = false, agentWorking: Boolean = false): PhoneOverlay {
            val turn = assistant.turn
            val working = turn != null || agentWorking
            val asking = assistant.asking || agentAsking || (working && question != null)
            val glow = when {
                access.bubble != true || turn?.onPhone != true || asking || looking -> Glow.Off
                else -> Glow.On
            }
            return PhoneOverlay(
                bubble = access.bubble == true && ground.free, glow = glow, look = PearState.of(assistant, voice, ground.ear), working = working, asking = asking, step = turn?.step, doing = turn?.step?.takeIf { turn.calls.isNotEmpty() || turn.waiting }, commands = turn?.commands ?: 0,
                question = question, replying = assistant.replying, liveVoice = voice.live.active,
            )
        }
    }
}
