package dev.icode.mobile.domain.setup

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AgentInstallJob
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentStatus
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.RuntimeInventory
import dev.icode.mobile.domain.RuntimeSize
import dev.icode.mobile.domain.RuntimeState
import dev.icode.mobile.domain.RuntimeToolAction
import dev.icode.mobile.domain.RuntimeToolWork
import dev.icode.mobile.domain.RuntimeTools
import dev.icode.mobile.domain.RuntimeToolsState
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelDownloadState
import dev.icode.mobile.domain.voice.LocalVoiceInventory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is ready, coming, missing or failed, and what comes next, at every point of a setup. */
class SetupRulesTest {
    private val larp = CodingAgentKind.LarpCode
    private val ready = RuntimeState.Ready("Ubuntu 24.04")
    private val absent = RuntimeState.NotInstalled("missing", RuntimeSize(30L * MB, 1_600L * MB))
    private val everyTool = RuntimeInventory(RuntimeTools.all.filter { it.id in RuntimeTools.standard }.flatMap { it.packages }.toSet())
    private val english = LocalModelCatalog.ENGLISH_STT
    private val wishes = SetupWishes(tools = RuntimeTools.standard, agent = larp, listening = english)

    private fun at(
        runtime: RuntimeState = ready,
        wishes: SetupWishes = this.wishes,
        tools: RuntimeToolsState = RuntimeToolsState(installed = everyTool),
        agents: CodingAgentsState = CodingAgentsState(checked = true),
        voice: LocalVoiceInventory = LocalVoiceInventory(),
        ran: Set<SetupPart> = emptySet(),
        news: SetupNews? = null,
    ): ICodeSnapshot = ICodeStateHolder.emptySnapshot().run {
        copy(runtime = runtime, runtimeTools = tools, codingAgents = agents, voice = this.voice.copy(localModels = voice), setup = SetupState(loaded = true, wishes = wishes, ran = ran, news = news))
    }

    private fun larpcode(job: AgentInstallJob? = null, installed: Boolean = false, active: CodingAgentKind? = null, checked: Boolean = true) =
        CodingAgentsState(checked = checked, activeAgent = active, statuses = mapOf(larp to CodingAgentStatus(larp, installed = installed, installJob = job)))

    @Test
    fun `it begins with Linux, and the voice beside it`() {
        assertEquals(setOf(SetupStep.InstallLinux, SetupStep.DownloadListening(english)), SetupRules.next(at(absent)))
        val now = Readiness.of(at(RuntimeState.Downloading(12L * MB, 30L * MB, "Downloading Ubuntu")))
        assertEquals(PartState.Coming("12 of 30 MB", 0.4f), now.linux)
        assertEquals(PartState.Coming("After Linux", waiting = true), now.tools)
        assertEquals(PartState.Coming("After Linux · 255 MB", waiting = true), now.assistant)
    }

    @Test
    fun `Linux brings its tools, the tools the agent`() {
        val none = RuntimeToolsState(installed = RuntimeInventory(emptySet()))
        val only = wishes.copy(listening = null)
        assertEquals(setOf(SetupStep.InstallTools(RuntimeTools.standard)), SetupRules.next(at(wishes = only, tools = none)))
        val working = none.copy(work = RuntimeToolWork(RuntimeToolAction.Install, listOf(RuntimeTools.Git)))
        assertEquals(emptySet<SetupStep>(), SetupRules.next(at(wishes = only, tools = working)))
        assertEquals(PartState.Coming("After the tools · 255 MB", waiting = true), Readiness.of(at(wishes = only, tools = working)).assistant)
        assertEquals(setOf(SetupStep.Done(SetupPart.Tools), SetupStep.InstallAgent(larp)), SetupRules.next(at(wishes = only)))
    }

    @Test
    fun `tools that failed do not hold up the agent, and are not tried again by themselves`() {
        val failed = RuntimeToolsState(RuntimeInventory(emptySet()), work = RuntimeToolWork(RuntimeToolAction.Install, listOf(RuntimeTools.Git), failure = "Temporary failure resolving ports.ubuntu.com"))
        val snapshot = at(wishes = wishes.copy(listening = null), tools = failed)
        assertEquals(setOf(SetupStep.InstallAgent(larp)), SetupRules.next(snapshot))
        assertEquals(PartState.Failed("No internet"), Readiness.of(snapshot).tools)
        assertEquals(PartState.Failed("It was stopped"), Readiness.of(at(tools = RuntimeToolsState(RuntimeInventory(emptySet())), ran = setOf(SetupPart.Tools))).tools)
    }

    @Test
    fun `an agent is not brought before it was asked whether it is there`() {
        val only = SetupWishes(agent = larp)
        assertEquals(emptySet<SetupStep>(), SetupRules.next(at(wishes = only, agents = larpcode(checked = false))))
        assertEquals(PartState.Failed("It could not be started"), Readiness.of(at(wishes = only, agents = larpcode(checked = false).copy(hostError = "no"))).assistant)
        assertEquals(setOf(SetupStep.UseAgent(larp)), SetupRules.next(at(wishes = only, agents = larpcode(installed = true))))
        assertEquals(setOf(SetupStep.Done(SetupPart.Assistant)), SetupRules.next(at(wishes = only, agents = larpcode(installed = true, active = larp))))
    }

    @Test
    fun `a download that was cut off says so and waits for Retry`() {
        val cut = AgentInstallJob("install", running = false, exitCode = 1, logLines = listOf("  158 / 255 MB", "download: unexpected EOF"), fraction = 0.62f)
        val snapshot = at(wishes = SetupWishes(agent = larp), agents = larpcode(cut), ran = setOf(SetupPart.Assistant))
        assertEquals(PartState.Failed("The download was cut off", 0.62f), Readiness.of(snapshot).assistant)
        assertEquals(emptySet<SetupStep>(), SetupRules.next(snapshot))
        assertEquals(SetupBar.Failed(SetupPart.Assistant, "LarpCode is missing", "The download was cut off", 0.62f), SetupRules.bar(snapshot))
        // Retry forgets that it ran: the old failure is no reason to wait.
        assertEquals(setOf(SetupStep.InstallAgent(larp)), SetupRules.next(snapshot.copy(setup = snapshot.setup.copy(ran = emptySet()))))
    }

    @Test
    fun `a Linux that failed is what the chat says, and what its Retry is for`() {
        val broken = RuntimeState.Failed("dial tcp: no such host", recoverable = true)
        val now = Readiness.of(at(broken, SetupWishes(agent = larp)))
        assertEquals(SetupPart.Linux to PartState.Failed("No internet"), now.failed)
        assertEquals("Linux is missing", SetupRules.bar(at(broken, SetupWishes(agent = larp)))?.title)
        assertNull(Readiness.of(at(absent, SetupWishes(agent = larp))).failed)
    }

    @Test
    fun `the bar says how far the whole is, and which part is at work`() {
        val half = AgentInstallJob("install", running = true, fraction = 0.48f)
        val bar = SetupRules.bar(at(wishes = SetupWishes(agent = larp), agents = larpcode(half)))
        assertEquals("LarpCode, 122 of 255 MB", bar?.words)
        assertTrue(bar!!.title.startsWith("Getting ready · "))
        assertEquals(SetupBar.Ready, SetupRules.bar(at(wishes = SetupWishes(), agents = larpcode(installed = true, active = larp), news = SetupNews.Ready)))
        assertEquals("Free to start, 285 MB", SetupRules.bar(at(absent, SetupWishes(), news = SetupNews.Offer))?.words)
        assertNull(SetupRules.bar(at(absent, SetupWishes())))
    }

    @Test
    fun `who chooses for themselves is asked once Linux is there, a model at once`() {
        val agent = SetupWishes(linux = true, choose = SetupAssistant.OtherAgent)
        assertTrue(SetupRules.bar(at(RuntimeState.Downloading(1, 2, ""), agent)) is SetupBar.Coming)
        assertEquals("Choose your agent", SetupRules.bar(at(wishes = agent))?.title)
        assertEquals("Add your model", SetupRules.bar(at(RuntimeState.Downloading(1, 2, ""), agent.copy(choose = SetupAssistant.OwnModel)))?.title)
        assertEquals(setOf(SetupStep.Done(SetupPart.Linux), SetupStep.Done(SetupPart.Assistant)), SetupRules.next(at(wishes = agent, agents = larpcode(installed = true, active = larp))))
    }

    @Test
    fun `the voice listens once it is here, and one stopped waits`() {
        val only = SetupWishes(listening = english)
        val here = LocalVoiceInventory(setOf(english, LocalModelCatalog.SMART_TURN_ID))
        assertEquals(setOf(SetupStep.UseListening(english)), SetupRules.next(at(wishes = only, voice = here)))
        val coming = LocalVoiceInventory(downloading = LocalModelDownloadState(english, 0.5f, totalMb = 40))
        assertEquals(PartState.Coming("20 of 40 MB", 0.5f), Readiness.of(at(wishes = only, voice = coming)).listening)
        assertEquals(PartState.Failed("It was stopped"), Readiness.of(at(wishes = only, ran = setOf(SetupPart.Listening))).listening)
        // Another model on its way is let finish.
        assertEquals(emptySet<SetupStep>(), SetupRules.next(at(wishes = only, voice = LocalVoiceInventory(downloading = LocalModelDownloadState("other", 0.5f)))))
    }

    @Test
    fun `an agent that went with Linux is gone, one not looked at yet is not`() {
        val none = SetupWishes()
        assertEquals(PartState.Missing(gone = true), Readiness.of(at(absent, none, agents = larpcode(active = larp))).assistant)
        assertEquals(PartState.Missing(gone = true), Readiness.of(at(wishes = none, agents = larpcode(active = larp))).assistant)
        assertEquals(PartState.Ready, Readiness.of(at(wishes = none, agents = larpcode(active = larp, checked = false))).assistant)
        assertEquals(PartState.Missing(), Readiness.of(at(wishes = none)).assistant)
    }

    @Test
    fun `nothing starts before the answers were read, or without a wish`() {
        assertEquals(emptySet<SetupStep>(), SetupRules.next(at(absent, SetupWishes())))
        val unread = at(absent)
        assertEquals(emptySet<SetupStep>(), SetupRules.next(unread.copy(setup = unread.setup.copy(loaded = false))))
    }

    @Test
    fun `a failure is said in one short line`() {
        assertEquals("Not enough free space", SetupWords.failure("write /root/x: no space left on device"))
        assertEquals("No internet", SetupWords.failure("dial tcp: lookup larpcode.ai: no such host"))
        assertEquals("The download was damaged", SetupWords.failure("the release SHA-256 checksum did not match"))
        assertEquals("No secure connection", SetupWords.failure("could not fetch the manifest: Get \"https://x\": tls: failed to verify certificate: x509: certificate signed by unknown authority"))
        assertEquals("It could not be installed", SetupWords.failure(null))
    }

    @Test
    fun `a card says why in short where that is known, else what the installer said`() {
        fun failed(said: String) = SetupWords.job(AgentInstallJob("install", running = false, exitCode = 1, logLines = listOf("line", said), phase = said))
        assertEquals("No internet", failed("Get \"https://opencode.ai/latest\": dial tcp: lookup opencode.ai: no such host"))
        assertEquals("needs glibc 2.40", failed("needs glibc 2.40"))
        assertEquals("Fetching the certificate list", SetupWords.job(AgentInstallJob("install", running = true, phase = "Fetching the certificate list")))
    }

    @Test
    fun `the first start shows the first page not answered`() {
        assertEquals(SetupPage.Voice, SetupState(answered = setOf(SetupPage.Assistant)).page)
        assertNull(SetupState().page)
    }

    private companion object {
        const val MB = 1024L * 1024
    }
}
