package dev.icode.mobile.domain.setup

import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.LocalSttKind

// Setting iCode up (docs/first-start-and-setup.md): what the user answered, and nothing else. What is
// ready is worked out each time from what iCode knows ([Readiness]), so it is right after a crash too.

/** The first start's pages, in their order. */
enum class SetupPage { Assistant, Voice, Running, GettingReady }

/** What a setup brings, in the order it comes; listening comes beside the others. */
enum class SetupPart(val title: String) {
    Linux("Linux"),
    Tools("Git and tools"),
    Assistant("Assistant"),
    Listening("Listening"),
}

/** Who is to do the work, as the first page asks it. */
enum class SetupAssistant { Agent, OtherAgent, OwnModel }

/** iCode's defaults, in this one place: they reach only people who never chose. */
object SetupDefaults {
    /** Free to start, and needs no account. */
    val AGENT = CodingAgentKind.LarpCode

    /** What an agent's download takes, where it is known, in MB. */
    fun sizeMb(agent: CodingAgentKind): Int? = if (agent == CodingAgentKind.LarpCode) 255 else null

    /** Linux's download where the runtime has not said it. */
    const val LINUX_MB = 30

    /** Who the default agent's questions go to. */
    const val AGENT_HOST = "opencode.ai"

    /** What hears [tag] (a BCP-47 tag) on this phone; null where the small recognizer does not know it. */
    fun listening(tag: String): LocalModelSpec? = LocalModelCatalog.knowing(tag).firstOrNull { it.sttKind == LocalSttKind.TinyAsr }
}

/** What the user asked for and is not all here yet; each goes once it is. */
data class SetupWishes(
    val linux: Boolean = false,
    /** The runtime's tools, by id; null: none asked for. */
    val tools: Set<String>? = null,
    val agent: CodingAgentKind? = null,
    /** They will choose the agent, or the model, themselves. */
    val choose: SetupAssistant? = null,
    /** The recognizer, by its model id. */
    val listening: String? = null,
) {
    /** Linux carries the tools and the agents. */
    val needsLinux: Boolean get() = linux || tools != null || agent != null
    val any: Boolean get() = needsLinux || choose != null || listening != null
}

/** What Home's bar still has to say once nothing is coming. */
enum class SetupNews { Offer, Ready }

/** The phone's way to the internet, as a download asks it. */
enum class SetupNetwork { Free, Metered, None }

/** The answers as they are stored, and what this run of iCode has seen of the work. */
data class SetupState(
    /** Read from the phone; until then nothing is asked and nothing is started. */
    val loaded: Boolean = false,
    val answered: Set<SetupPage> = SetupPage.entries.toSet(),
    val wishes: SetupWishes = SetupWishes(),
    val news: SetupNews? = null,
    /** Listening on this phone was offered at the microphone, and answered. */
    val listeningAnswered: Boolean = false,
    /** iCode was here before these pages were. */
    val known: Boolean = false,
    /** What was started since iCode started: one that is neither here nor running now has failed. */
    val ran: Set<SetupPart> = emptySet(),
    val network: SetupNetwork = SetupNetwork.Free,
) {
    /** The first start's page to show; null: it is over. */
    val page: SetupPage? get() = SetupPage.entries.firstOrNull { it !in answered }
}
