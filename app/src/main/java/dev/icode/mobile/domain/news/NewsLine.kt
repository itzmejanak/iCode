package dev.icode.mobile.domain.news

import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.PearState

/** What comes before what. [Undo] stands above all, for its seconds. */
enum class NewsRank { Undo, NeedsYou, Failed, LostText, Running, Done, Offer }

/** The colour behind it, as a job's row has it; [Plain] has none. */
enum class NewsTone { Plain, Accent, Amber, Red, Green }

/** What it leads with: a thing's icon, or the assistant's face. */
enum class NewsMark(val face: PearState? = null) {
    Trash, Done, Problem, LeftOut, Account, Update, Text, Linux, Tools, Agent, Voice, Git, Files,
    Asking(PearState.Asking), Working(PearState.Working), Confused(PearState.Confused), Excited(PearState.Excited), Hello(PearState.Hello),
}

/** What a tap does. */
sealed interface NewsWay {
    data class Ask(val intent: ICodeIntent) : NewsWay

    /** What [job] says, live, in the terminal sheet. */
    data class Output(val job: String) : NewsWay

    data class SignIn(val agent: CodingAgentKind) : NewsWay

    data class AddProvider(val provider: AssistantProviderKind) : NewsWay

    /** The chat whose turn waits for an answer. */
    data class Question(val workspace: String? = null) : NewsWay

    /** What [job] left out by name, in its sheet. */
    data class Skipped(val job: String) : NewsWay

    /** Inline Git token sign-in that retries [retry] once saved. */
    data class GitSignIn(val host: String, val retry: ICodeIntent.TransferIntent) : NewsWay

    /** Return to Clone with the last typed address so the user can fix it. */
    data object FixClone : NewsWay

    data object Chat : NewsWay

    data object Setup : NewsWay

    data object LostText : NewsWay

    data object Conflicts : NewsWay

    data object Problems : NewsWay
}

data class NewsStep(val label: String, val way: NewsWay)

/** One thing iCode has to say at the foot of Home and Files (docs/design-and-navigation.md), made by [News]. */
data class NewsLine(
    /** The same while it is the same news: what the user put away is kept by it. */
    val id: String,
    val rank: NewsRank,
    val tone: NewsTone,
    val mark: NewsMark,
    val title: String,
    val words: String,
    /** How far it is; null where nothing is measured. */
    val fraction: Float? = null,
    /** Its button. */
    val step: NewsStep? = null,
    /** A tap on all of it. */
    val opens: NewsWay? = null,
    /** Puts it away; null for what stays until it is done. */
    val leave: ICodeIntent? = null,
    /** Read once is enough: it goes as its page is left. */
    val passing: Boolean = false,
    /** When it goes by itself. */
    val until: Long? = null,
)
