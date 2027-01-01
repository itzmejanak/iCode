package dev.icode.mobile.domain.setup

import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.RuntimeState
import dev.icode.mobile.domain.RuntimeTools
import dev.icode.mobile.domain.RuntimeToolsState
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.news.NewsLine
import dev.icode.mobile.domain.news.NewsMark
import dev.icode.mobile.domain.news.NewsRank
import dev.icode.mobile.domain.news.NewsStep
import dev.icode.mobile.domain.news.NewsTone
import dev.icode.mobile.domain.news.NewsWay
import dev.icode.mobile.domain.voice.LocalModelCatalog

/** What to do next for a setup, each done by the part of iCode that owns it. */
sealed interface SetupStep {
    data object InstallLinux : SetupStep
    data class InstallTools(val tools: Set<String>, val licences: Set<String> = emptySet()) : SetupStep
    data class InstallAgent(val agent: CodingAgentKind) : SetupStep

    /** It is here: it answers from now on, and the wish is done. */
    data class UseAgent(val agent: CodingAgentKind) : SetupStep
    data class DownloadListening(val model: String) : SetupStep

    /** It is here: it listens from now on, and the wish is done. */
    data class UseListening(val model: String) : SetupStep

    /** [part] is here and needs nothing more. */
    data class Done(val part: SetupPart) : SetupStep
}

object SetupRules {
    /** Linux, then its standard tools, then the agent, then the tools added to them; listening beside them. A part that failed waits for its Retry, and holds up only what needs it. */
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
                    now.listening.due -> add(SetupStep.DownloadListening(model))
                }
            }
            if (wishes.model != null && now.assistant == PartState.Ready) add(SetupStep.Done(SetupPart.Assistant))
            if (!wishes.needsLinux) return@buildSet
            if (snapshot.runtime is RuntimeState.NotInstalled) add(SetupStep.InstallLinux)
            if (snapshot.runtime !is RuntimeState.Ready) return@buildSet
            if (wishes.linux && wishes.tools == null && wishes.agent == null) add(SetupStep.Done(SetupPart.Linux))
            wishes.tools?.let { tools ->
                when {
                    now.tools == PartState.Ready -> add(SetupStep.Done(SetupPart.Tools))
                    now.tools.due -> add(SetupStep.InstallTools(standardFirst(tools, snapshot.runtimeTools), wishes.licences))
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

    /** The standard tools of [wished] while one is missing, so that nothing waits on a large one; then all. */
    private fun standardFirst(wished: Set<String>, tools: RuntimeToolsState): Set<String> =
        wished.intersect(RuntimeTools.standard).takeIf { them -> RuntimeTools.all.any { it.id in them && !tools.isInstalled(it) } } ?: wished

    /** What there is to say about it on the line of news ([NewsLine]); null when there is nothing. */
    fun news(snapshot: ICodeSnapshot): NewsLine? {
        val setup = snapshot.setup
        if (!setup.loaded) return null
        val now = Readiness.of(snapshot)
        val answers = now.assistant == PartState.Ready
        // One step is left to the user: the rest is done.
        fun left(id: String, title: String, words: String, label: String, way: NewsWay) =
            NewsLine(id, NewsRank.Done, NewsTone.Amber, NewsMark.Asking, title, words, step = NewsStep(label, way), opens = way)
        if (!answers) setup.wishes.model?.let { return left("setup:add", "Add ${it.label}", if (it.asksBaseUrl) "With its address" else "With its API key", "Add", NewsWay.AddProvider(it)) }
        now.wanted.forEach { part ->
            (now.of(part) as? PartState.Failed)?.let {
                return NewsLine("setup:failed", NewsRank.Failed, NewsTone.Red, NewsMark.Confused, "${now.name(part)} is missing", it.words, it.fraction, NewsStep("Retry", NewsWay.Ask(SetupIntent.Retry(part))), NewsWay.Setup)
            }
        }
        val coming = now.wanted.filter { now.of(it) is PartState.Coming }
        (coming.firstOrNull { (now.of(it) as PartState.Coming).waiting.not() } ?: coming.firstOrNull())?.let { part ->
            val words = (now.of(part) as PartState.Coming).words
            val all = overall(now, setup.wishes.listening)
            return NewsLine("setup:coming", NewsRank.Running, NewsTone.Accent, NewsMark.Working, "Getting ready, ${(all * 100).toInt()} %", "${now.name(part)}, ${words.replaceFirstChar(Char::lowercase)}", all, opens = NewsWay.Setup)
        }
        return when {
            setup.news == SetupNews.Ready && now.signIn != null ->
                left("setup:sign-in", "Sign in to ${now.signIn.displayName}", "With your ${SetupDefaults.offer(now.signIn).needs}", "Sign In", NewsWay.SignIn(now.signIn))
            setup.news == SetupNews.Ready && answers ->
                NewsLine("setup:ready", NewsRank.Done, NewsTone.Green, NewsMark.Excited, "Ready", "Ask something", step = NewsStep("Start", NewsWay.Chat), opens = NewsWay.Chat, leave = SetupIntent.BarSeen, passing = true)
            setup.news == SetupNews.Offer && !answers ->
                NewsLine("setup:offer", NewsRank.Offer, NewsTone.Plain, NewsMark.Hello, "No assistant", "Free to start, ${ByteSize.fromMegabytes(sizeMb(snapshot))}", step = NewsStep("Set Up", NewsWay.Ask(SetupIntent.SetUpAgent())), opens = NewsWay.Chat, leave = SetupIntent.BarSeen)
            else -> null
        }
    }

    /** What setting up [agent] downloads, in MB: Linux too where it is missing. */
    fun sizeMb(snapshot: ICodeSnapshot, agent: CodingAgentKind = Readiness.of(snapshot).offered): Int =
        SetupDefaults.offer(agent).mb + if (hasLinux(snapshot)) 0 else SetupDefaults.LINUX_MB

    /** The free space a setup asks for, in bytes: Linux's own, and the agent where one comes along. */
    fun neededBytes(snapshot: ICodeSnapshot, agent: CodingAgentKind?): Long =
        ((snapshot.runtime as? RuntimeState.NotInstalled)?.size?.freeBytes ?: 0L) + (agent?.let { SetupDefaults.offer(it).mb } ?: 0) * 1024L * 1024

    fun hasLinux(snapshot: ICodeSnapshot): Boolean = snapshot.runtime is RuntimeState.Ready || snapshot.runtime == RuntimeState.Unknown

    /** How far the whole setup is: each part by what it downloads. */
    private fun overall(now: Readiness, listening: String?): Float {
        val weights = now.wanted.associateWith { part ->
            when (part) {
                SetupPart.Linux -> SetupDefaults.LINUX_MB
                SetupPart.Tools -> TOOLS_MB
                SetupPart.Assistant -> now.agent?.let { SetupDefaults.offer(it).mb } ?: 0
                SetupPart.Listening -> listening?.let(LocalModelCatalog::byId)?.let(LocalModelCatalog::partsOf).orEmpty().sumOf { it.sizeMb }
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
}
