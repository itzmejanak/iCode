package dev.icode.mobile.domain.setup

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AgentInstallJob
import dev.icode.mobile.domain.BackgroundWorkRules
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentStatus
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.DownloadsRules
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.RuntimeInventory
import dev.icode.mobile.domain.RuntimeState
import dev.icode.mobile.domain.RuntimeToolAction
import dev.icode.mobile.domain.RuntimeToolDownload
import dev.icode.mobile.domain.RuntimeToolWork
import dev.icode.mobile.domain.RuntimeTools
import dev.icode.mobile.domain.RuntimeToolsState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tools to add while iCode is set up: what is offered, and when each has its turn. */
class SetupToolsTest {
    private val codex = CodingAgentKind.Codex
    private val standard = RuntimeInventory(RuntimeTools.all.filter { it.recommended }.flatMap { it.packages }.toSet())
    private val node = RuntimeTools.NodeJs

    private fun at(tools: RuntimeToolsState, wishes: SetupWishes, agent: CodingAgentStatus = CodingAgentStatus(codex), ran: Set<SetupPart> = emptySet()): ICodeSnapshot =
        ICodeStateHolder.emptySnapshot().copy(
            runtime = RuntimeState.Ready("Ubuntu 24.04"), runtimeTools = tools,
            codingAgents = CodingAgentsState(checked = true, statuses = mapOf(codex to agent)), setup = SetupState(loaded = true, wishes = wishes, ran = ran),
        )

    private fun standing(snapshot: ICodeSnapshot) = SetupTools.of(snapshot).associate { (node, standing) -> node.id to standing }

    @Test
    fun `every tool is listed once, what can be added first, also while others install`() {
        val work = RuntimeToolWork(RuntimeToolAction.Install, RuntimeTools.all.filter { it.recommended }, activeToolId = "ssh-client", completedIds = setOf("git"))
        val all = SetupTools.of(at(RuntimeToolsState(RuntimeInventory(emptySet()), work = work), SetupWishes(tools = RuntimeTools.standard + "curl")))
        val by = all.associate { (node, standing) -> node.id to standing }
        assertEquals(RuntimeTools.all.size - RuntimeTools.ndks.size + 1, all.size)
        assertEquals(listOf(ToolStanding.Here, ToolStanding.Working, ToolStanding.Coming, ToolStanding.Coming), listOf("git", "ssh-client", "ripgrep", "curl").map(by::get))
        assertEquals(ToolStanding.Offered, by["android-ndk"])
        assertEquals(all.count { it.second == ToolStanding.Offered }, all.indexOfFirst { it.second != ToolStanding.Offered })
    }

    @Test
    fun `adding one brings what it needs, less what is here or on its way`() {
        val snapshot = at(RuntimeToolsState(standard), SetupWishes(tools = setOf("curl")))
        assertEquals(listOf("android-sdk", "cmake"), SetupTools.toAdd(setOf("cmake", "git", "curl"), snapshot).map { it.id })
        assertEquals(emptyList<String>(), SetupTools.toAdd(emptySet(), snapshot).map { it.id })
        // Before Linux is here nothing is known to be installed.
        assertEquals(listOf("nodejs"), SetupTools.toAdd(setOf("nodejs"), at(RuntimeToolsState(), SetupWishes(tools = RuntimeTools.standard))).map { it.id })
    }

    @Test
    fun `the size stands in the line once it is measured`() {
        val row = SetupTools.of(at(RuntimeToolsState(standard), SetupWishes())).first { it.first.id == "nodejs" }.first
        assertEquals("node, npm and npx", SetupTools.words(row, RuntimeToolsState(standard)))
        val measured = RuntimeToolsState(standard, downloads = mapOf("nodejs" to RuntimeToolDownload(mapOf("node.tar.xz" to 30L * 1024 * 1024))))
        assertTrue(SetupTools.words(row, measured).startsWith("node, npm and npx · 30"))
    }

    @Test
    fun `the assistant does not wait for what was added, and that comes next`() {
        val wishes = SetupWishes(tools = RuntimeTools.standard + node.id, agent = codex)
        // The standard tools first, alone.
        assertEquals(setOf<SetupStep>(SetupStep.InstallTools(RuntimeTools.standard)), SetupRules.next(at(RuntimeToolsState(RuntimeInventory(emptySet())), wishes)))
        // Then the agent.
        val then = at(RuntimeToolsState(standard), wishes)
        assertEquals(setOf<SetupStep>(SetupStep.InstallAgent(codex)), SetupRules.next(then))
        assertEquals(PartState.Coming("3 of 4 · after Codex", 0.75f, waiting = true), Readiness.of(then).tools)
        // Then the rest, also when the agent failed.
        val rest = SetupStep.InstallTools(wishes.tools.orEmpty())
        assertTrue(rest in SetupRules.next(at(RuntimeToolsState(standard), wishes, CodingAgentStatus(codex, installed = true))))
        val failed = CodingAgentStatus(codex, installJob = AgentInstallJob("install", running = false, exitCode = 1))
        assertEquals(setOf<SetupStep>(rest), SetupRules.next(at(RuntimeToolsState(standard), wishes, failed, ran = setOf(SetupPart.Assistant))))
    }

    @Test
    fun `an agent of several files is counted as one download`() {
        fun job(vararg lines: String) = AgentInstallJob("install", running = true, logLines = lines.toList(), phase = "Extracting…", fraction = 0.5f)
        val first = job("Downloading codex", "  36% (45 / 122 MB)")
        assertEquals("45 of 145 MB", SetupWords.download(first, codex))
        assertEquals(45f / 145, SetupWords.share(first, codex))
        val second = job("  36% (45 / 122 MB)", "  100% (122 / 122 MB)", "Downloading the host", "  50% (11 / 23 MB)")
        assertEquals("133 of 145 MB", SetupWords.download(second, codex))
        // Between two files the step is said, and the row does not fall back.
        val between = job("  100% (122 / 122 MB)", "Checksum verified. Extracting...")
        assertEquals("Extracting…", SetupWords.download(between, codex))
        assertEquals(122f / 145, SetupWords.share(between, codex))
        // One that has grown since is counted as large as it is.
        assertEquals("100 of 160 MB", SetupWords.download(job("  62% (100 / 160 MB)"), codex))
    }

    @Test
    fun `the count takes in what was added, in every place that shows it`() {
        val first = RuntimeToolWork(RuntimeToolAction.Install, RuntimeTools.all.filter { it.recommended }, activeToolId = "git")
        val none = RuntimeToolsState(RuntimeInventory(emptySet()), work = first)
        fun words(snapshot: ICodeSnapshot) = (Readiness.of(snapshot).tools as PartState.Coming).words
        assertEquals("Installing Git · 1 of 3", words(at(none, SetupWishes(tools = RuntimeTools.standard))))
        val wishes = SetupWishes(tools = RuntimeTools.standard + setOf("nodejs", "curl"))
        val installing = at(none, wishes)
        assertEquals("Installing Git · 1 of 5", words(installing))
        assertEquals("Installing Git · 1 of 5", DownloadsRules.of(installing).first { it.id == DownloadsRules.TOOLS }.title)
        assertEquals("Installing Git · 1 of 5", BackgroundWorkRules.of(installing).first { it.title.startsWith("Installing Git") }.title)
        assertEquals(5, SetupTools.asked(installing).size)
        // The run of what was added goes on from there.
        val second = RuntimeToolWork(RuntimeToolAction.Install, listOf(node, RuntimeTools.Curl), activeToolId = "nodejs")
        val then = at(RuntimeToolsState(standard, work = second), wishes)
        assertEquals("Installing Node.js ${RuntimeTools.NODE_VERSION} · 4 of 5", words(then))
        assertEquals(0.6f, (Readiness.of(then).tools as PartState.Coming).fraction)
        // Between the two runs the row neither empties nor says it is done.
        assertEquals(PartState.Coming("Starting…", 0.6f, due = true), Readiness.of(at(RuntimeToolsState(standard), wishes)).tools)
        // One alone needs no count, and removing counts only itself.
        assertEquals("Installing curl", words(at(RuntimeToolsState(standard, work = second.copy(tools = listOf(RuntimeTools.Curl), activeToolId = "curl")), SetupWishes(tools = setOf("curl")))))
        val removing = second.copy(action = RuntimeToolAction.Remove)
        assertEquals("Removing Node.js ${RuntimeTools.NODE_VERSION} · 1 of 2", SetupTools.work(at(RuntimeToolsState(standard, work = removing), wishes))?.headline)
    }
}
