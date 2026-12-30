package dev.icode.mobile.domain

/** The turn in hand: one at a time, in the chat it started in. */
data class AssistantTurn(
    /** Its workspace's location; null for a chat in none, which works in `$HOME` (docs/design-and-navigation.md). */
    val workspace: String?,
    val workspaceName: String,
    val session: String,
    /** "Thinking…", "Read src/App.kt", "Waiting for your answer", "Compacting the chat…". */
    val step: String,
    /** The reply being written, as far as it has come; null between replies, and where replies come whole. */
    val live: AssistantLive? = null,
    /** It has acted on the phone: the screen's edges glow while it works (docs/voice-and-phone-control.md). */
    val onPhone: Boolean = false,
    /** Read aloud, as Spoken replies said when it was sent: its instructions ask for a short spoken answer. */
    val aloud: Boolean = false,
    /** The terminal tab the running call's command runs in: its step shows it live while it runs (docs/assistant-and-mcp.md). */
    val terminal: AssistantTerminal? = null,
    /** The calls under way, by their ID: what it does now, told by the calls themselves ([calling], [answered]). */
    val calls: Map<String, AssistantCall> = emptyMap(),
    /** How many commands it has begun: some are over before anyone could see them run. */
    val commands: Int = 0,
    /** One of its tools has changed a file: said when it ends ([AssistantTurnEnd]). */
    val changedFiles: Boolean = false,
    /** It waits to try again, as [step] says: the model is busy, a limit is reached or the connection broke. Whatever comes ends it. */
    val waiting: Boolean = false,
)

/** The turn at its next [step]. */
fun AssistantTurn.at(step: String): AssistantTurn = copy(step = step, waiting = false)

/** The turn while [call] runs. */
fun AssistantTurn.calling(call: AssistantCall): AssistantTurn =
    at(call.summary).copy(calls = calls + (call.id to call), commands = commands + if (call.kind == AssistantToolKind.Command) 1 else 0)

/** The turn once [callId] has its answer: what still runs is what it does, and after the last one the model is [thinking] again. */
fun AssistantTurn.answered(callId: String, thinking: String): AssistantTurn =
    copy(calls = calls - callId, terminal = terminal?.takeIf { it.callId != callId }).let { it.at(it.does(thinking)) }

/** The turn stopped while [call] still waited to be allowed: it never began. An agent asks under an ID of its own, so there its command tells. */
fun AssistantTurn.unallowed(call: AssistantCall): AssistantTurn =
    copy(calls = calls.filterValues { it.id != call.id && (it.command == null || it.command != call.summary) })

/** The turn as the model writes: with nothing running it is [thinking], whatever it waited for before, such as a new try. */
fun AssistantTurn.writing(thinking: String): AssistantTurn = if (!waiting && (calls.isNotEmpty() || step == thinking)) this else at(does(thinking))

private fun AssistantTurn.does(thinking: String) = calls.values.lastOrNull()?.summary ?: thinking

/**
 * A turn that ended (docs/design-and-navigation.md): its workspace and chat, how many have ended so far, whether its
 * tools changed a file, and how it ended: [stopped] by the user, with a [failure], or finished.
 */
data class AssistantTurnEnd(
    val workspace: String?,
    val number: Int,
    val changedFiles: Boolean,
    val session: String? = null,
    val failure: String? = null,
    val stopped: Boolean = false,
    /** Android had no internet when it ended. */
    val offline: Boolean = false,
    /** How long it worked, in ms. */
    val took: Long = 0,
) {
    val failed: Boolean get() = failure != null && !stopped
}
