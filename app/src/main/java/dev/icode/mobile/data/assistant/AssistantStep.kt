package dev.icode.mobile.data.assistant

import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantElsewhere
import dev.icode.mobile.domain.AssistantQuestion
import dev.icode.mobile.domain.AssistantReply
import dev.icode.mobile.domain.AssistantToolKind
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import org.json.JSONObject

/**
 * The step a turn is on, for the tools that need it (docs/voice-and-phone-control.md): the calls of
 * the reply being run, and the picture the step leaves for the model, sent with its results.
 */
internal class AssistantStep(
    /** What a tool says it is doing now, for the turn's step: an MCP server's progress (docs/assistant-and-mcp.md). */
    val progress: (String) -> Unit = {},
    /** The call [callId] runs in the terminal tab [session]: its step shows that tab live while it runs (docs/assistant-and-mcp.md). */
    val terminal: (callId: String, session: String) -> Unit = { _, _ -> },
    /** The call asks the user its questions and waits for the reply (docs/assistant-and-mcp.md). */
    val clarify: suspend (call: AssistantCall, questions: List<AssistantQuestion>) -> AssistantReply = { _, _ -> AssistantReply.Skipped },
    /** The user takes a step themselves — a password, a payment — and the turn waits for Done. Last: a trailing lambda is this. */
    val handOver: suspend (why: String) -> Unit = {},
) {
    @Volatile
    var calls: List<AssistantCall> = emptyList()
        internal set

    /** The call running now. */
    @Volatile
    var current: AssistantCall? = null
        internal set

    /** The model the turn asks sees pictures: a step may leave one. */
    @Volatile
    var seesPictures: Boolean = false
        internal set

    private val picture = AtomicReference<AssistantPicture?>()

    /** What each call's command printed, as printed: its result keeps it for the replay. */
    private val printed = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun leavePrinted(callId: String, text: String) {
        printed[callId] = text
    }

    fun takePrinted(callId: String): String? = printed.remove(callId)

    /** [call] is the last of this reply's calls to any of [tools]: the one after which the screen is read once. */
    fun lastOf(call: String, tools: Set<String>): Boolean = calls.isEmpty() || calls.lastOrNull { it.tool in tools }?.id == call

    /** [shown] goes to the model with this step's results, in place of any left before. */
    fun leave(shown: AssistantPicture) = picture.set(shown)

    /** The picture left, taken: a later step never sends it again. */
    fun take(): AssistantPicture? = picture.getAndSet(null)
}

/**
 * A tool that acts in a place outside the files (docs/voice-and-phone-control.md, docs/assistant-and-mcp.md) —
 * an app on the phone, an MCP server: the gate asks about the place, as about a folder outside.
 */
internal interface AssistantPlaceActor {
    /** The place [arguments] act in; null when it cannot be known yet, or the call needs no asking. Never throws. */
    fun place(arguments: JSONObject): AssistantElsewhere?

    /** Every place [arguments] act in, for a call whose steps open others: each is asked about. */
    fun places(arguments: JSONObject): List<AssistantElsewhere> = listOfNotNull(place(arguments))

    /**
     * How a call with no place is asked about: as a read — an app not known yet, a server's tool set to
     * run — unless the tool's own kind holds there, as a command in the chat's own terminal tab does.
     */
    val placeless: AssistantToolKind get() = AssistantToolKind.Read
}

/**
 * Where the call running now may act, by the chat's mode and the user's answers: for one that comes to
 * another place on its way. [AssistantGate] puts it in the call's context; without a gate nothing is asked.
 */
internal class AssistantAllowed(val allows: (AssistantElsewhere) -> Boolean) : AbstractCoroutineContextElement(AssistantAllowed) {
    companion object Key : CoroutineContext.Key<AssistantAllowed>
}
