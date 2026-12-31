package dev.icode.mobile.domain.setup

import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.ByteSize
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

/** iCode's defaults, in this one place: they reach only people who never chose. */
object SetupDefaults {
    /** Free to start, and needs no account. */
    val AGENT = CodingAgentKind.LarpCode

    /** What is said of an agent before it is brought; the sizes are those of December 2026, as its installer counts them. */
    fun offer(agent: CodingAgentKind): AgentOffer = when (agent) {
        CodingAgentKind.LarpCode -> AgentOffer(243, "opencode.ai")
        CodingAgentKind.OpenCode -> AgentOffer(122, "opencode.ai")
        CodingAgentKind.Codex -> AgentOffer(145, "OpenAI", needs = "OpenAI account")
        CodingAgentKind.Claude -> AgentOffer(334, "Anthropic", needs = "Anthropic account")
        CodingAgentKind.DeepSeekHarness -> AgentOffer(700, "DeepSeek", needs = "DeepSeek key")
        CodingAgentKind.Antigravity -> AgentOffer(118, "Google", needs = "Google account")
    }

    /** The coding agents beside iCode's default. */
    val otherAgents: List<CodingAgentKind> get() = CodingAgentKind.entries - AGENT

    /** Linux's download where the runtime has not said it. */
    const val LINUX_MB = 30

    /** What hears [tag] (a BCP-47 tag) on this phone; null where the small recognizer does not know it. */
    fun listening(tag: String): LocalModelSpec? = LocalModelCatalog.knowing(tag).firstOrNull { it.sttKind == LocalSttKind.TinyAsr }
}

/** An agent before it is here: its download in MB, who its questions go to, and what it [needs] to answer; null: it is free to start. */
data class AgentOffer(val mb: Int, val host: String, val needs: String? = null) {
    val words: String get() = "${needs ?: "Free to start"} · ${ByteSize.fromMegabytes(mb)}"
}

/** What the user asked for and is not all here yet; each goes once it is. */
data class SetupWishes(
    val linux: Boolean = false,
    /** The runtime's tools, by id; null: none asked for. */
    val tools: Set<String>? = null,
    /** The licences the user accepted for them, by id. */
    val licences: Set<String> = emptySet(),
    val agent: CodingAgentKind? = null,
    /** A model of their own is to answer, from this provider; they add its key or address themselves. */
    val model: AssistantProviderKind? = null,
    /** The recognizer, by its model id. */
    val listening: String? = null,
) {
    /** Linux carries the tools and the agents. */
    val needsLinux: Boolean get() = linux || tools != null || agent != null
    val any: Boolean get() = needsLinux || model != null || listening != null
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
