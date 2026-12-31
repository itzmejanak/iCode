package dev.icode.mobile.domain.setup

import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentStatus
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.RuntimeState
import dev.icode.mobile.domain.RuntimeToolRules
import dev.icode.mobile.domain.RuntimeTools
import dev.icode.mobile.domain.voice.LocalModelCatalog

/** How far a part of iCode is (docs/first-start-and-setup.md). */
sealed interface PartState {
    data object Ready : PartState

    /** Not here, and nobody asked for it. [gone]: it was here before. */
    data class Missing(val gone: Boolean = false) : PartState

    /** On its way, said as [words]: [waiting] for another part first, or [due], nothing having started it yet. */
    data class Coming(val words: String, val fraction: Float? = null, val waiting: Boolean = false, val due: Boolean = false) : PartState

    data class Failed(val words: String, val fraction: Float? = null) : PartState
}

/**
 * The one rule for what is ready, coming, missing or failed: the first start, Home, the chat, the floating
 * panel, the microphone and the commit message all ask it. It reads what iCode knows and stores nothing.
 */
data class Readiness(
    val linux: PartState,
    val tools: PartState,
    val assistant: PartState,
    val listening: PartState,
    /** The agent [assistant] is about; null where the user's own model answers, or none is meant yet. */
    val agent: CodingAgentKind?,
    /** The agent that is here and answers only once the user has signed in; null where nothing is in the way. */
    val signIn: CodingAgentKind?,
    /** What was asked for, in the order it comes. */
    val wanted: List<SetupPart>,
) {
    fun of(part: SetupPart): PartState = when (part) {
        SetupPart.Linux -> linux
        SetupPart.Tools -> tools
        SetupPart.Assistant -> assistant
        SetupPart.Listening -> listening
    }

    fun name(part: SetupPart): String = if (part == SetupPart.Assistant) agent?.displayName ?: part.title else part.title

    /** What keeps the assistant from coming, and why: itself, or Linux under it. That part is what Retry is for. */
    val failed: Pair<SetupPart, PartState.Failed>?
        get() = (assistant as? PartState.Failed)?.let { SetupPart.Assistant to it }
            ?: (linux as? PartState.Failed)?.takeIf { assistant is PartState.Coming }?.let { SetupPart.Linux to it }

    /** What answered is not there any more. */
    val gone: Boolean get() = (assistant as? PartState.Missing)?.gone == true

    /** The agent a set-up card brings: the one meant, else iCode's default. */
    val offered: CodingAgentKind get() = agent ?: SetupDefaults.AGENT

    companion object {
        fun of(snapshot: ICodeSnapshot): Readiness {
            val setup = snapshot.setup
            val wishes = setup.wishes
            val linux = linux(snapshot)
            val asked = tools(snapshot, linux)
            val agent = agent(snapshot)
            // What was added to the standard tools comes after the agent: it may be large, and one installer at a time writes Linux's packages.
            val added = (asked as? PartState.Coming)?.due == true && RuntimeTools.all.none { it.recommended && it.id in wishes.tools.orEmpty() && !snapshot.runtimeTools.isInstalled(it) }
            val assistant = assistant(snapshot, agent, linux, asked.takeUnless { added })
            val tools = if (added && wishes.agent != null && assistant is PartState.Coming) added(snapshot, wishes.agent) else asked
            return Readiness(
                linux = linux,
                tools = tools,
                assistant = assistant,
                listening = listening(snapshot),
                agent = agent,
                signIn = agent?.takeIf { assistant == PartState.Ready && signedOut(snapshot.codingAgents.statusOf(it)) },
                wanted = buildList {
                    if (wishes.needsLinux) add(SetupPart.Linux)
                    if (wishes.tools != null) add(SetupPart.Tools)
                    if (wishes.agent != null || wishes.model != null) add(SetupPart.Assistant)
                    if (wishes.listening != null) add(SetupPart.Listening)
                },
            )
        }

        /** The assistant answers, as far as is known: an agent not asked yet counts as here. */
        fun answers(snapshot: ICodeSnapshot): Boolean = of(snapshot).assistant == PartState.Ready

        private fun linux(snapshot: ICodeSnapshot): PartState = when (val state = snapshot.runtime) {
            is RuntimeState.Ready, RuntimeState.Unknown -> PartState.Ready
            is RuntimeState.Downloading -> PartState.Coming(part(state.receivedBytes, state.totalBytes), state.fraction)
            is RuntimeState.Installing -> PartState.Coming(state.label, state.fraction)
            is RuntimeState.Failed -> PartState.Failed(SetupWords.failure(state.reason))
            is RuntimeState.NotInstalled -> if (snapshot.setup.wishes.needsLinux) DUE else PartState.Missing()
        }

        private fun tools(snapshot: ICodeSnapshot, linux: PartState): PartState {
            val work = SetupTools.work(snapshot)
            if (work != null) {
                return work.failure?.let { PartState.Failed(SetupWords.failure(it), work.overallFraction) } ?: PartState.Coming(work.headline, work.overallFraction)
            }
            val wanted = snapshot.setup.wishes.tools ?: return if (linux == PartState.Ready) PartState.Ready else PartState.Missing()
            if (linux != PartState.Ready) return PartState.Coming("After Linux", waiting = true)
            val installed = snapshot.runtimeTools.installed ?: return PartState.Coming(STARTING)
            val asked = RuntimeTools.all.filter { it.id in wanted }
            val here = asked.count { RuntimeToolRules.isInstalled(it, installed) }
            return when {
                here == asked.size -> PartState.Ready
                SetupPart.Tools in snapshot.setup.ran -> PartState.Failed(SetupWords.STOPPED)
                else -> DUE.copy(fraction = here.toFloat() / asked.size)
            }
        }

        /** What was added to the tools waits for [agent]: "3 of 5 · after Codex". */
        private fun added(snapshot: ICodeSnapshot, agent: CodingAgentKind): PartState {
            val asked = SetupTools.asked(snapshot)
            val here = asked.count { (_, standing) -> standing == ToolStanding.Here }
            val after = "fter ${agent.displayName}"
            return PartState.Coming(if (here == 0) "A$after" else "$here of ${asked.size} · a$after", here.toFloat() / asked.size, waiting = true)
        }

        /** It needs an account and has none, nor a provider of iCode's; one not asked about yet has none so far. */
        private fun signedOut(status: CodingAgentStatus): Boolean =
            status.installed && SetupDefaults.offer(status.kind).needs != null && status.signedIn != true && status.providerCount == 0

        /** The agent asked for, else the one that answers, else one being installed. */
        private fun agent(snapshot: ICodeSnapshot): CodingAgentKind? {
            val agents = snapshot.codingAgents
            return snapshot.setup.wishes.agent ?: agents.activeAgent
                ?: agents.statuses.values.firstOrNull { it.installJob?.running == true && !it.installed && !snapshot.assistant.settings.ready }?.kind
        }

        private fun assistant(snapshot: ICodeSnapshot, agent: CodingAgentKind?, linux: PartState, tools: PartState?): PartState {
            val wished = snapshot.setup.wishes.agent != null
            if (agent == null) return if (snapshot.assistant.settings.ready) PartState.Ready else PartState.Missing()
            val agents = snapshot.codingAgents
            val status = agents.statusOf(agent)
            val job = status.installJob?.takeIf { it.kind != "uninstall" }
            return when {
                // While Linux is mended nobody knows yet whether the agent lived through it.
                linux is PartState.Coming && !wished -> PartState.Coming("After Linux", waiting = true)
                linux != PartState.Ready -> if (wished) PartState.Coming(waits(SetupPart.Linux, agent), waiting = true) else PartState.Missing(gone = true)
                status.installed -> PartState.Ready
                job?.running == true -> PartState.Coming(SetupWords.download(job, agent), SetupWords.share(job, agent))
                // Nobody has asked yet whether it is there: not a reason to say it is gone, nor to bring it again.
                !agents.checked && !wished -> PartState.Ready
                !agents.checked -> if (agents.hostError != null && !agents.checking) PartState.Failed(SetupWords.NOT_STARTED) else PartState.Coming(STARTING)
                !wished -> PartState.Missing(gone = true)
                // Done, and not looked at yet.
                job?.exitCode == 0 -> PartState.Coming(STARTING, 1f)
                SetupPart.Assistant in snapshot.setup.ran ->
                    if (job?.exitCode == null) PartState.Coming(STARTING) else PartState.Failed(SetupWords.failure(job.logLines.lastOrNull()), job.fraction)
                tools is PartState.Coming -> PartState.Coming(waits(SetupPart.Tools, agent), waiting = true)
                else -> DUE
            }
        }

        private fun listening(snapshot: ICodeSnapshot): PartState {
            val models = snapshot.voice.localModels
            val wanted = snapshot.setup.wishes.listening?.let(LocalModelCatalog::byId) ?: return PartState.Ready
            val download = models.downloading?.takeIf { it.modelId == wanted.id }
            return when {
                models.ready(wanted) -> PartState.Ready
                download?.running == true -> PartState.Coming(download.words, download.progress)
                download?.error != null -> PartState.Failed(SetupWords.failure(download.error), download.progress)
                SetupPart.Listening in snapshot.setup.ran -> PartState.Failed(SetupWords.STOPPED)
                else -> DUE
            }
        }

        private fun waits(first: SetupPart, agent: CodingAgentKind): String =
            "${if (first == SetupPart.Linux) "After Linux" else "After the tools"} · ${ByteSize.fromMegabytes(SetupDefaults.offer(agent).mb)}"
    }
}

/** "12 of 30 MB", or what has come where the whole is not known. */
internal fun part(done: Long, total: Long): String =
    if (total > 0) "${done / MIB} of ${ByteSize.format(total)}" else ByteSize.format(done)

private const val MIB = 1024L * 1024
private const val STARTING = "Starting…"
private val DUE = PartState.Coming(STARTING, due = true)
