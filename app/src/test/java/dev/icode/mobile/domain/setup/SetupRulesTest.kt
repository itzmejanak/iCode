package dev.icode.mobile.domain.setup

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AgentInstallJob
import dev.icode.mobile.domain.AssistantProviderKind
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
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.news.NewsRank
import dev.icode.mobile.domain.news.NewsWay
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelDownloadState
import dev.icode.mobile.domain.voice.LocalVoiceInventory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertEquals(PartState.Coming("After Linux · 243 MB", waiting = true), now.assistant)
    }

    @Test
    fun `Linux brings its tools, the tools the agent`() {
        val none = RuntimeToolsState(installed = RuntimeInventory(emptySet()))
        val only = wishes.copy(listening = null)
        assertEquals(setOf(SetupStep.InstallTools(RuntimeTools.standard)), SetupRules.next(at(wishes = only, tools = none)))
        val working = none.copy(work = RuntimeToolWork(RuntimeToolAction.Install, listOf(RuntimeTools.Git)))
        assertEquals(emptySet<SetupStep>(), SetupRules.next(at(wishes = only, tools = working)))
        assertEquals(PartState.Coming("After the tools · 243 MB", waiting = true), Readiness.of(at(wishes = only, tools = working)).assistant)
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
        val cut = AgentInstallJob("install", running = false, exitCode = 1, logLines = listOf("  151 / 243 MB", "download: unexpected EOF"), fraction = 0.62f)
        val snapshot = at(wishes = SetupWishes(agent = larp), agents = larpcode(cut), ran = setOf(SetupPart.Assistant))
        assertEquals(PartState.Failed("The download was cut off", 0.62f), Readiness.of(snapshot).assistant)
        assertEquals(emptySet<SetupStep>(), SetupRules.next(snapshot))
        val news = checkNotNull(SetupRules.news(snapshot))
        assertEquals(listOf("LarpCode is missing", "The download was cut off", 0.62f, NewsRank.Failed), listOf(news.title, news.words, news.fraction, news.rank))
        assertEquals(NewsWay.Ask(SetupIntent.Retry(SetupPart.Assistant)), news.step?.way)
        // Retry forgets that it ran: the old failure is no reason to wait.
        assertEquals(setOf(SetupStep.InstallAgent(larp)), SetupRules.next(snapshot.copy(setup = snapshot.setup.copy(ran = emptySet()))))
    }

    @Test
    fun `a Linux that failed is what the chat says, and what its Retry is for`() {
        val broken = RuntimeState.Failed("dial tcp: no such host", recoverable = true)
        val now = Readiness.of(at(broken, SetupWishes(agent = larp)))
        assertEquals(SetupPart.Linux to PartState.Failed("No internet"), now.failed)
        assertEquals("Linux is missing", SetupRules.news(at(broken, SetupWishes(agent = larp)))?.title)
        assertNull(Readiness.of(at(absent, SetupWishes(agent = larp))).failed)
    }

    @Test
    fun `the bar says how far the whole is, and which part is at work`() {
        val half = AgentInstallJob("install", running = true, fraction = 0.48f)
        val bar = SetupRules.news(at(wishes = SetupWishes(agent = larp), agents = larpcode(half)))
        assertEquals("LarpCode, 116 of 243 MB", bar?.words)
        assertTrue(bar!!.title.startsWith("Getting ready, "))
        val ready = SetupRules.news(at(wishes = SetupWishes(), agents = larpcode(installed = true, active = larp), news = SetupNews.Ready))
        assertEquals("setup:ready", ready?.id)
        assertTrue("read once is enough", ready!!.passing)
        assertEquals("Free to start, 273 MB", SetupRules.news(at(absent, SetupWishes(), news = SetupNews.Offer))?.words)
        assertNull(SetupRules.news(at(absent, SetupWishes())))
    }

    @Test
    fun `a model of their own is asked for at once, and Linux comes meanwhile`() {
        val own = SetupWishes(linux = true, model = AssistantProviderKind.Anthropic)
        val asked = SetupRules.news(at(RuntimeState.Downloading(1, 2, ""), own))
        assertEquals(NewsWay.AddProvider(AssistantProviderKind.Anthropic), asked?.opens)
        assertEquals("Add Anthropic" to "With its API key", asked?.title to asked?.words)
        assertEquals("With its address", SetupRules.news(at(wishes = own.copy(model = AssistantProviderKind.Ollama)))?.words)
        assertEquals(setOf(SetupStep.Done(SetupPart.Linux), SetupStep.Done(SetupPart.Assistant)), SetupRules.next(at(wishes = own, agents = larpcode(installed = true, active = larp))))
    }

    @Test
    fun `an agent that needs an account is ready once it has one`() {
        val codex = CodingAgentKind.Codex
        fun here(signedIn: Boolean?, providers: Int = 0) = at(
            wishes = SetupWishes(), news = SetupNews.Ready,
            agents = CodingAgentsState(checked = true, activeAgent = codex, statuses = mapOf(codex to CodingAgentStatus(codex, installed = true, signedIn = signedIn, providerCount = providers))),
        )
        assertEquals(NewsWay.SignIn(codex), SetupRules.news(here(signedIn = false))?.step?.way)
        assertEquals("With your OpenAI account", SetupRules.news(here(signedIn = null))?.words)
        assertEquals("setup:ready", SetupRules.news(here(signedIn = true))?.id)
        // A provider of iCode's answers in its place.
        assertEquals("setup:ready", SetupRules.news(here(signedIn = false, providers = 1))?.id)
        // Who had it before is told nothing on Home.
        assertNull(SetupRules.news(here(signedIn = false).run { copy(setup = setup.copy(news = null)) }))
        assertNull(Readiness.of(at(agents = larpcode(installed = true, active = larp))).signIn)
    }

    @Test
    fun `any agent is brought like the default, its size said before`() {
        val claude = CodingAgentKind.Claude
        val snapshot = at(absent, SetupWishes(agent = claude))
        assertEquals("After Linux · 334 MB", (Readiness.of(snapshot).assistant as PartState.Coming).words)
        assertEquals(364, SetupRules.sizeMb(snapshot, claude))
        assertEquals("Anthropic account · 334 MB", SetupDefaults.offer(claude).words)
        assertEquals("Free to start · 122 MB", SetupDefaults.offer(CodingAgentKind.OpenCode).words)
        assertFalse(SetupDefaults.AGENT in SetupDefaults.otherAgents)
    }

    @Test
    fun `a download is counted as its installer counts it`() {
        fun said(line: String, fraction: Float? = 0.42f) = SetupWords.download(AgentInstallJob("install", running = true, logLines = listOf("Downloading…", line), phase = "Downloading release…", fraction = fraction), CodingAgentKind.Codex)
        assertEquals("51 of 145 MB", said("  42% (51 / 122 MB)"))
        assertEquals("25 of 145 MB", said("  40% (25 of 63 MB)"))
        assertEquals("60 of 145 MB", said("Downloading 42%"))
        assertEquals("Downloading release…", said("Checksum verified. Extracting..."))
    }

    @Test
    fun `the voice listens once it is here, and one stopped waits`() {
        val only = SetupWishes(listening = english)
        val here = LocalVoiceInventory(setOf(english, LocalModelCatalog.SMART_TURN_ID))
        assertEquals(setOf(SetupStep.UseListening(english)), SetupRules.next(at(wishes = only, voice = here)))
        val coming = LocalVoiceInventory(downloads = listOf(LocalModelDownloadState(english, 0.5f, totalMb = 40)))
        assertEquals(PartState.Coming("20 of 40 MB", 0.5f), Readiness.of(at(wishes = only, voice = coming)).listening)
        assertEquals(PartState.Failed("It was stopped"), Readiness.of(at(wishes = only, ran = setOf(SetupPart.Listening))).listening)
        // Another model on its way holds nothing up: this one is asked for, and has its turn after it.
        assertEquals(setOf(SetupStep.DownloadListening(english)), SetupRules.next(at(wishes = only, voice = LocalVoiceInventory(downloads = listOf(LocalModelDownloadState("other", 0.5f))))))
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
