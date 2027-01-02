package dev.icode.mobile.domain

// The assistant (docs/assistant-and-mcp.md): iCode's own chat beside the workspace. These are the
// only assistant types screens see; the engine behind them stays inside data/assistant/engine.

/** Where the assistant's model is served from: a built-in provider client, or any OpenAI-compatible server. */
enum class AssistantProviderKind(
    val label: String,
    /** A request without an API key is refused by this provider. */
    val needsKey: Boolean,
    /** The form asks for the server's address. */
    val asksBaseUrl: Boolean,
    /** What the address field starts with; null where the user must type it. */
    val defaultBaseUrl: String? = null,
) {
    OpenAI("OpenAI", needsKey = true, asksBaseUrl = false),
    Anthropic("Anthropic", needsKey = true, asksBaseUrl = false),
    Google("Google Gemini", needsKey = true, asksBaseUrl = false),
    DeepSeek("DeepSeek", needsKey = true, asksBaseUrl = false),
    OpenRouter("OpenRouter", needsKey = true, asksBaseUrl = false),

    /** An Ollama server: in the runtime on this phone by default. */
    Ollama("Ollama", needsKey = false, asksBaseUrl = true, defaultBaseUrl = "http://127.0.0.1:11434"),

    /** Groq, LM Studio, vLLM…: the address up to and including `/v1`. */
    OpenAICompatible("OpenAI-compatible", needsKey = false, asksBaseUrl = true),
}

/** How much a model reasons before it answers, in the words its provider uses. */
enum class AssistantEffort(val label: String) {
    Minimal("Minimal"),
    Low("Low"),
    Medium("Medium"),
    High("High"),
    Max("Max"),

    /** A model that thinks or does not (Ollama): no level between. */
    On("On"),
}

/** What a turn may do: implement, plan, answer, or orchestrate. */
enum class AssistantMode(val label: String, val description: String) {
    Code("Code", "Changes files and runs commands"),
    Plan("Plan", "Reads and plans, changes nothing"),
    Ask("Ask", "Reads and answers, changes nothing"),
    Orchestrator("Orchestrator", "Plans, builds and checks step by step"),
}

/** A model as the assistant knows it: its limits, its efforts, and what it reads besides text. */
data class AssistantModel(
    val id: String,
    /** Tokens it reads at most; null when neither the built-in catalogue nor the user knows. */
    val contextWindow: Long? = null,
    /** Tokens it writes at most in one reply; null when unknown. */
    val maxOutput: Long? = null,
    /** Empty: no choice to offer. */
    val efforts: List<AssistantEffort> = emptyList(),
    /** It reasons before it answers; it reads images, and documents (PDF), sent with a message. */
    val reasons: Boolean = false,
    val images: Boolean = false,
    val documents: Boolean = false,
    /** Known in iCode's built-in catalogue; otherwise these facts come from the user or server. */
    val known: Boolean = false,
) {
    /** What a provider keeps of it: its ID, and for a model outside the catalogue, what the user said of it. */
    val spec: AssistantModelSpec
        get() = if (known) AssistantModelSpec(id) else AssistantModelSpec(id, contextWindow, maxOutput, images, reasons)
}

/** A model as a provider keeps it: its ID, and what the user says of one outside the built-in catalogue. */
data class AssistantModelSpec(
    val id: String,
    val contextWindow: Long? = null,
    val maxOutput: Long? = null,
    val images: Boolean = false,
    /** It reasons before it answers: its provider's efforts are offered. */
    val reasoning: Boolean = false,
)

/** A provider the user added: never its key, only whether one is saved. */
data class AssistantProvider(
    /** iCode's own. */
    val id: String,
    val kind: AssistantProviderKind,
    /** As it is listed: its kind's label unless the user named it ("DeepSeek"). */
    val name: String,
    /** Asked only where [AssistantProviderKind.asksBaseUrl]; null otherwise. */
    val baseUrl: String?,
    val hasKey: Boolean,
    /** The models it offers the chat, in the user's order, as the engine knows them. */
    val models: List<AssistantModel>,
)

/** The chat's model: one of a provider's. */
data class AssistantChoice(val provider: String, val model: String) : ModelChoice

/** What the user set for the assistant; never a key. */
data class AssistantSettings(
    val providers: List<AssistantProvider> = emptyList(),
    /** Null until a provider has a model. */
    val choice: AssistantChoice? = null,
    /** What runs without asking, every chat's to start with (docs/assistant-and-mcp.md). */
    val permission: AssistantPermission = AssistantPermission.AskFirst,
    /** Null: the provider's default ("Auto"). */
    val effort: AssistantEffort? = null,
    val mode: AssistantMode = AssistantMode.Code,
    /** The model chosen for commit messages (Settings › Source Control); null: the chat's. What writes them: [ModelChoices]. */
    val commitChoice: ModelChoice? = null,
) {
    val provider: AssistantProvider? get() = providers.firstOrNull { it.id == choice?.provider }
    val model: AssistantModel? get() = provider?.models?.firstOrNull { it.id == choice?.model }

    /** A model is chosen: the chat can be used. */
    val ready: Boolean get() = model != null
}

/** A provider's models as its server lists them, for its settings page. */
data class AssistantAvailable(
    /** The provider being edited: its ID, or "" for one being added. */
    val provider: String,
    val loading: Boolean = true,
    val models: List<AssistantModel> = emptyList(),
    /** Why the server could not be asked, in the words the page shows. */
    val failure: String? = null,
)

/** What a file sent with a message is to the model. */
enum class AssistantAttachmentKind { Text, Image, Document }

/** A file sent with a message, as it was then. */
data class AssistantAttachment(
    /** "src/App.kt" for a workspace's file; its own name for one from the phone. */
    val name: String,
    val kind: AssistantAttachmentKind = AssistantAttachmentKind.Text,
    /** A text file's text, bounded. */
    val text: String = "",
    /** An image's or a document's bytes, kept in its chat's folder; null for text. */
    val file: String? = null,
    val mimeType: String = "text/plain",
    /** A file of the chat's workspace, [name] its path there: a tap on it opens it in the editor. */
    val inWorkspace: Boolean = false,
)

/** The conversation as the model sees it; the page is drawn from it ([AssistantRules.entries]). [User.answeredBy] is the coding agent's own session that answered (docs/chat-memory.md). */
sealed interface AssistantMessage {
    data class User(val text: String, val attachments: List<AssistantAttachment> = emptyList(), val answeredBy: String? = null) : AssistantMessage

    /**
     * What the model said, and the tools it asked for. [reasoning] is what it thought first, where
     * its provider sends that: shown on the page, never sent back to the model.
     */
    data class Reply(val text: String, val calls: List<AssistantCall> = emptyList(), val reasoning: String = "") : AssistantMessage

    /** The answers to the calls of the reply right before it. */
    data class Results(val results: List<AssistantResult>) : AssistantMessage

    /**
     * The chat before this point, summarized by the model to fit its context: later turns
     * send this summary in place of what it covers; the page still shows everything.
     */
    data class Compacted(val summary: String) : AssistantMessage
}

/** A call waiting for the user: a change, a command, or a reach outside the workspace. */
data class AssistantApproval(
    val call: AssistantCall,
    /** What it will do, in full enough to judge: the command, or the file it changes. */
    val detail: String,
    /** The text a change writes, coloured on its page as its file is (docs/editor-and-language-services.md). */ val code: List<AssistantCode> = emptyList(),
    /** What it reaches outside the chat's workspace; null when it asks as a change or a command only. */
    val reach: AssistantReach? = null,
    /** Asked each time, in every mode (docs/assistant-and-mcp.md): no "Allow in". */
    val always: Boolean = false,
)

/** A turn waiting between steps: step limit, phone hand-over, an on-demand Android permission (#73), or phone control. */
data class AssistantPause(val kind: Kind, val detail: String, val permission: SystemPermission? = null) {
    enum class Kind(val question: String, val proceed: String) {
        StepLimit("Keep going?", "Continue"),
        HandOver("Your turn", "Done"),
        Permission("Permission needed", "Allow"),
        PhoneControl("Phone Control is off", "Turn On"),
    }
}

/**
 * The user's answer to an approval. [AllowInChat] opens, for this chat until iCode closes, the
 * [AssistantReach.roots] of an outside call, or the chat's workspace (Auto in workspace) for a
 * change or a command (docs/assistant-and-mcp.md).
 */
enum class AssistantAnswer { Allow, AllowInChat, Deny }

/** A streamed reply as far as it has come: what the model thought, and its answer so far. */
data class AssistantLive(val reasoning: String, val text: String)

/** One chat of a workspace, as its history lists it. */
data class AssistantSession(val id: String, val title: String, val updatedAt: Long) {
    /** What deleting it does, as each chat asks before it does. */
    val deletion: String get() = "“$title” is deleted from this phone. Its changes to your files stay."
}

/** The assistant as the screens show it. */
data class AssistantState(
    val settings: AssistantSettings = AssistantSettings(),
    /** Built-in catalogue per provider: models that chat and call tools, with their limits. */
    val catalogue: Map<AssistantProviderKind, List<AssistantModel>> = emptyMap(),
    /** The provider its settings page shows: its ID, or "" for one being added. */
    val editing: String = "",
    /** The kind chosen for a provider being added, from the sheet of kinds. */
    val adding: AssistantProviderKind? = null,
    /** The models its server lists, once asked. */
    val available: AssistantAvailable? = null,
    /** The page has opened [workspace]'s chats, newest first in [sessions]: a workspace's location, or null for the chats in none. */
    val opened: Boolean = false,
    val workspace: String? = null,
    val sessions: List<AssistantSession> = emptyList(),
    /** The chat shown; null for a new one, not yet written to. */
    val session: String? = null,
    val messages: List<AssistantMessage> = emptyList(),
    /** Tokens the last request of this chat used; with [AssistantModel.contextWindow], how full it is. */
    val contextTokens: Long? = null,
    /** Which external agent produced [contextTokens], or null for native iCode Assistant. */
    val contextUsageAgent: String? = null,
    val turn: AssistantTurn? = null,
    /** The last turn to end, in any chat; null until one has. */
    val ended: AssistantTurnEnd? = null,
    val approval: AssistantApproval? = null,
    /** The turn waits between steps for the user to go on (docs/voice-and-phone-control.md). */
    val pause: AssistantPause? = null,
    /** The model's questions, waiting for the user's reply (docs/assistant-and-mcp.md). */
    val clarification: AssistantClarification? = null,
    /** The chat shown answered "Allow in" its workspace: it runs as Auto in workspace until iCode closes. */
    val allowedInWorkspace: Boolean = false,
    /** The chat shown's own terminal tab, once the menu's Terminal opened it. */
    val tab: String? = null,
    /** Why the last turn stopped short; the next one clears it. */
    val failure: String? = null,
    /** A commit message being written, or written and not yet in the commit field. */
    val commitMessage: AssistantCommitMessage? = null,
    /** Text prefilled into the composer by another page (e.g. Ask the Assistant from the editor). */
    val prefill: String? = null,
) {
    val running: Boolean get() = turn != null

    /** The turn in hand has ended: what it waited on goes with it, and its end is said in [ended]. */
    fun turnEnded(failure: String? = null, stopped: Boolean = false, offline: Boolean = false, took: Long = 0): AssistantState = copy(
        turn = null, approval = null, pause = null, clarification = null,
        ended = turn?.let { AssistantTurnEnd(it.workspace, (ended?.number ?: 0) + 1, it.changedFiles, it.session, failure, stopped, offline, took) } ?: ended,
    )

    /** The page shows [session] of [workspace]. */
    fun shows(workspace: String?, session: String?): Boolean = opened && this.workspace == workspace && this.session == session

    /** Why the turn of [session] failed, when it was the last to end and its chat was not the one shown: said as that chat opens. */
    fun failureOf(workspace: String?, session: String?): String? =
        ended?.takeIf { turn == null && it.failed && it.workspace == workspace && it.session == session }?.failure

    /** The user did something about the failure: it is not said again. */
    fun withoutFailure(): AssistantState = copy(failure = null, ended = ended?.copy(failure = null))

    /** The turn waits for the user: an approval, a pause, or the model's questions. */
    val asking: Boolean get() = turn != null && (approval != null || pause != null || clarification != null)

    /** The chat shown's mode: the setting, raised by its own answers. */
    val permission: AssistantPermission get() = AssistantPermissions.effective(settings.permission, allowedInWorkspace)

    /** The turn in hand belongs to the chat shown, not to another one. */
    val runningHere: Boolean get() = turn != null && turn.workspace == workspace && turn.session == session

    /** The turn of the chat shown waits on its questions: a message sent now is the reply (docs/assistant-and-mcp.md). */
    val replying: Boolean get() = runningHere && clarification != null
}

/**
 * A commit message the model writes from [workspace]'s staged changes
 * (docs/assistant-and-mcp.md): being written, written, or why it could not be.
 */
data class AssistantCommitMessage(
    val workspace: String,
    val message: String? = null,
    val failure: String? = null,
) {
    val writing: Boolean get() = message == null && failure == null
}

/** What the commit field asks for, about the open workspace's staged changes. */
enum class CommitMessageIntent : ICodeIntent.AssistantIntent {
    Write,
    /** The writing ends, and nothing of it is shown. */
    Stop,
    /** The written message is in the field, or its failure was read: it is not offered again. */
    Taken,
}
