package dev.icode.mobile.domain.setup

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AgentInstallJob
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentStatus
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.RuntimeState
import dev.icode.mobile.domain.RuntimeToolAction
import dev.icode.mobile.domain.RuntimeToolWork
import dev.icode.mobile.domain.RuntimeTools
import dev.icode.mobile.domain.RuntimeToolsState
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelDownloadState
import dev.icode.mobile.domain.voice.LocalVoiceInventory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a tap on a part's row shows, while it works and after. */
class SetupOutputTest {
    private val codex = CodingAgentKind.Codex
    private val english = LocalModelCatalog.ENGLISH_STT
    private val wishes = SetupWishes(tools = RuntimeTools.standard, agent = codex, listening = english)

    private fun at(change: ICodeSnapshot.() -> ICodeSnapshot) = ICodeStateHolder.emptySnapshot()
        .copy(runtime = RuntimeState.Ready("Ubuntu 24.04"), codingAgents = CodingAgentsState(checked = true), setup = SetupState(loaded = true, wishes = wishes)).change()

    private fun of(snapshot: ICodeSnapshot, before: Map<SetupPart, SetupOutput> = emptyMap()) =
        SetupOutput.of(snapshot, Readiness.of(snapshot), SetupPart.entries, before)

    @Test
    fun `each part shows what its installer says`() {
        val said = of(
            at {
                copy(
                    runtimeTools = RuntimeToolsState(work = RuntimeToolWork(RuntimeToolAction.Install, listOf(RuntimeTools.Git), log = listOf("Unpacking git"))),
                    voice = voice.copy(localModels = LocalVoiceInventory(downloads = listOf(LocalModelDownloadState(english, 0.5f, totalMb = 40)))),
                )
            },
        )
        assertEquals(listOf("Unpacking git"), said.getValue(SetupPart.Tools).lines)
        assertEquals("20 of 40 MB", said.getValue(SetupPart.Listening).lines.last())
        assertEquals("Linux · Ready", said.getValue(SetupPart.Linux).title)
        assertTrue("✓ Ubuntu 24.04" in said.getValue(SetupPart.Linux).lines)
        assertEquals(SetupOutput("Codex", "Assistant", emptyList(), "After the tools · 145 MB"), said[SetupPart.Assistant])
    }

    @Test
    fun `a part that waits says so once, however often the page is worked out`() {
        val waiting = at { copy(runtime = RuntimeState.NotInstalled("missing")) }
        val once = of(waiting)
        assertEquals(listOf("After Linux · 145 MB"), once.getValue(SetupPart.Assistant).lines)
        assertEquals(once, of(waiting, of(waiting, once)))
        // Its turn comes nearer: the new words take the place of the old.
        val nearer = at { copy(runtimeTools = RuntimeToolsState(work = RuntimeToolWork(RuntimeToolAction.Install, listOf(RuntimeTools.Git)))) }
        assertEquals(listOf("After the tools · 145 MB"), of(nearer, once).getValue(SetupPart.Assistant).lines)
    }

    @Test
    fun `what was said stays once the part is done, and is said once`() {
        val working = of(at { copy(voice = voice.copy(localModels = LocalVoiceInventory(downloads = listOf(LocalModelDownloadState(english, 0.9f, totalMb = 40))))) })
        val done = at { copy(voice = voice.copy(localModels = LocalVoiceInventory(setOf(english, LocalModelCatalog.SMART_TURN_ID)))) }
        val once = of(done, working).getValue(SetupPart.Listening)
        assertEquals("Listening · Ready", once.title)
        assertEquals(working.getValue(SetupPart.Listening).lines + "✓ Ready", once.lines)
        assertEquals(once, of(done, of(done, working)).getValue(SetupPart.Listening))
    }

    @Test
    fun `an agent that is here still shows how it came`() {
        val job = AgentInstallJob("install", running = false, exitCode = 0, logLines = listOf("Downloading codex", "Installed"))
        val said = of(at { copy(codingAgents = CodingAgentsState(checked = true, activeAgent = codex, statuses = mapOf(codex to CodingAgentStatus(codex, installed = true, installJob = job)))) })
        assertEquals(SetupOutput("Codex · Ready", "Assistant", listOf("Downloading codex", "Installed"), "✓ Ready"), said[SetupPart.Assistant])
    }
}
