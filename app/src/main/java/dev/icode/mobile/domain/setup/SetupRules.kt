package dev.icode.mobile.domain.setup

import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.RuntimeState
import dev.icode.mobile.domain.voice.LocalModelCatalog

/** What to do next for a setup, each done by the part of iCode that owns it. */
sealed interface SetupStep {
    data object InstallLinux : SetupStep
    data class InstallTools(val tools: Set<String>) : SetupStep
    data class InstallAgent(val agent: CodingAgentKind) : SetupStep

    /** It is here: it answers from now on, and the wish is done. */
    data class UseAgent(val agent: CodingAgentKind) : SetupStep
    data class DownloadListening(val model: String) : SetupStep

    /** It is here: it listens from now on, and the wish is done. */
    data class UseListening(val model: String) : SetupStep

    /** [part] is here and needs nothing more. */
    data class Done(val part: SetupPart) : SetupStep
}

/** The bar of a setup, above Home's bottom bar: one line, one action (docs/first-start-and-setup.md). */
sealed interface SetupBar {
    val title: String
    val words: String

    data class Coming(override val title: String, override val words: String, val fraction: Float) : SetupBar
    data class Failed(val part: SetupPart, override val title: String, override val words: String, val fraction: Float?) : SetupBar

    /** Linux is here; [choose] what does the work. */
    data class Choose(val choose: SetupAssistant, override val title: String, override val words: String) : SetupBar
    data object Ready : SetupBar {
        override val title = "Ready"
        override val words = "Ask something, or say it"
    }
    data class Offer(override val words: String) : SetupBar {
        override val title = "No assistant yet"
    }
}

object SetupRules {
    /** Linux, then its tools, then the agent; listening beside them. A part that failed waits for its Retry, and holds up only what needs it. */
    fun next(snapshot: ICodeSnapshot): Set<SetupStep> {
        val setup = snapshot.setup
        val wishes = setup.wishes
        if (!setup.loaded || !wishes.any) return emptySet()
        val now = Readiness.of(snapshot)
        return buildSet {
            wishes.listening?.let { model ->
                when {
                    now.listening == PartState.Ready -> add(SetupStep.UseListening(model))
                    LocalModelCatalog.byId(model) == null -> add(SetupStep.Done(SetupPart.Listening))
                    // One model downloads at a time: another's is let finish.
                    now.listening.due && snapshot.voice.localModels.downloading?.running != true -> add(SetupStep.DownloadListening(model))
                }
            }
            if (wishes.choose != null && now.assistant == PartState.Ready) add(SetupStep.Done(SetupPart.Assistant))
            if (!wishes.needsLinux) return@buildSet
            if (snapshot.runtime is RuntimeState.NotInstalled) add(SetupStep.InstallLinux)
            if (snapshot.runtime !is RuntimeState.Ready) return@buildSet
            if (wishes.linux && wishes.tools == null && wishes.agent == null) add(SetupStep.Done(SetupPart.Linux))
            wishes.tools?.let { tools ->
                when {
                    now.tools == PartState.Ready -> add(SetupStep.Done(SetupPart.Tools))
                    now.tools.due -> add(SetupStep.InstallTools(tools))
                }
            }
            wishes.agent?.let { agent ->
                when {
                    now.assistant != PartState.Ready -> if (now.assistant.due) add(SetupStep.InstallAgent(agent))
                    snapshot.codingAgents.activeAgent != agent -> add(SetupStep.UseAgent(agent))
                    else -> add(SetupStep.Done(SetupPart.Assistant))
                }
            }
        }
    }

    /** What needs the user first, then what failed, then what is coming, then the news. */
    fun bar(snapshot: ICodeSnapshot): SetupBar? {
        val setup = snapshot.setup
        if (!setup.loaded) return null
        val now = Readiness.of(snapshot)
        val answers = now.assistant == PartState.Ready
        if (!answers && setup.wishes.choose == SetupAssistant.OwnModel) return SetupBar.Choose(SetupAssistant.OwnModel, "Add your model", "OpenAI, Anthropic, Ollama…")
        if (!answers && setup.wishes.choose == SetupAssistant.OtherAgent && now.agent == null && snapshot.runtime is RuntimeState.Ready) {
            return SetupBar.Choose(SetupAssistant.OtherAgent, "Choose your agent", "Codex, Claude Code, OpenCode…")
        }
        now.wanted.forEach { part ->
            (now.of(part) as? PartState.Failed)?.let { return SetupBar.Failed(part, "${now.name(part)} is missing", it.words, it.fraction) }
        }
        val coming = now.wanted.filter { now.of(it) is PartState.Coming }
        (coming.firstOrNull { (now.of(it) as PartState.Coming).waiting.not() } ?: coming.firstOrNull())?.let { part ->
            val words = (now.of(part) as PartState.Coming).words
            val all = overall(now)
            return SetupBar.Coming("Getting ready · ${(all * 100).toInt()} %", "${now.name(part)}, ${words.replaceFirstChar(Char::lowercase)}", all)
        }
        return when {
            setup.news == SetupNews.Ready && answers -> SetupBar.Ready
            setup.news == SetupNews.Offer && !answers -> SetupBar.Offer("Free to start, ${ByteSize.fromMegabytes(sizeMb(snapshot))}")
            else -> null
        }
    }

    /** What setting up the default agent downloads, in MB: Linux too where it is missing. */
    fun sizeMb(snapshot: ICodeSnapshot, agent: CodingAgentKind = Readiness.of(snapshot).offered): Int =
        (SetupDefaults.sizeMb(agent) ?: 0) + if (hasLinux(snapshot)) 0 else SetupDefaults.LINUX_MB

    /** The free space a setup asks for, in bytes: Linux's own, and the agent where one comes along. */
    fun neededBytes(snapshot: ICodeSnapshot, agent: CodingAgentKind?): Long =
        ((snapshot.runtime as? RuntimeState.NotInstalled)?.size?.freeBytes ?: 0L) + (agent?.let(SetupDefaults::sizeMb) ?: 0) * 1024L * 1024

    fun hasLinux(snapshot: ICodeSnapshot): Boolean = snapshot.runtime is RuntimeState.Ready || snapshot.runtime == RuntimeState.Unknown

    /** How far the whole setup is: each part by what it downloads. */
    private fun overall(now: Readiness): Float {
        val weights = now.wanted.associateWith { part ->
            when (part) {
                SetupPart.Linux -> SetupDefaults.LINUX_MB
                SetupPart.Tools -> TOOLS_MB
                SetupPart.Assistant -> now.agent?.let(SetupDefaults::sizeMb) ?: 0
                SetupPart.Listening -> LISTENING_MB
            }.toFloat()
        }
        val whole = weights.values.sum().takeIf { it > 0f } ?: return 0f
        return weights.entries.sumOf { (part, weight) ->
            val done = when (val state = now.of(part)) {
                PartState.Ready -> 1f
                is PartState.Coming -> state.fraction ?: 0f
                else -> 0f
            }
            (done * weight).toDouble()
        }.toFloat() / whole
    }

    private val PartState.due: Boolean get() = this is PartState.Coming && due

    private const val TOOLS_MB = 45
    private const val LISTENING_MB = 40
}
