package dev.icode.mobile.data.setup

import dev.icode.mobile.data.assistant.InMemoryPreferences
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.CodingAgentIntent
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.CodingAgentStatus
import dev.icode.mobile.domain.CodingAgentsState
import dev.icode.mobile.domain.DeviceInfoConsent
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.LocalModelIntent
import dev.icode.mobile.domain.RuntimeInstallReason
import dev.icode.mobile.domain.RuntimeInventory
import dev.icode.mobile.domain.RuntimeState
import dev.icode.mobile.domain.RuntimeToolAction
import dev.icode.mobile.domain.RuntimeToolWork
import dev.icode.mobile.domain.RuntimeTools
import dev.icode.mobile.domain.RuntimeToolsState
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.SystemAccess
import dev.icode.mobile.domain.setup.SetupNetwork
import dev.icode.mobile.domain.setup.SetupNews
import dev.icode.mobile.domain.setup.SetupPage
import dev.icode.mobile.domain.setup.SetupPart
import dev.icode.mobile.domain.setup.SetupWishes
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelDownloadState
import dev.icode.mobile.domain.voice.LocalVoiceInventory
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechWay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The owner of a setup: what it asks of whom, and what it keeps, through a restart too. */
class SetupCoordinatorTest {
    private val preferences = InMemoryPreferences()
    private val sent = mutableListOf<ICodeIntent>()
    private val heard = mutableListOf<String>()
    private val larp = CodingAgentKind.LarpCode
    private val english = LocalModelCatalog.ENGLISH_STT

    private fun begin(first: ICodeSnapshot.() -> ICodeSnapshot = { this }): Pair<ICodeStateHolder, SetupCoordinator> {
        val holder = ICodeStateHolder()
        holder.update { it.copy(runtime = RuntimeState.NotInstalled("missing"), systemAccess = SystemAccess(notifications = false, unrestrictedBattery = false), workspacesLoaded = true).first() }
        val setup = SetupCoordinator(holder, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), SetupStore(preferences), flowOf(SetupNetwork.Free), { model, language -> heard += "$model/$language" }, { heard += "now" }) { sent += it }
        setup.start()
        return holder to setup
    }

    @Test
    fun `a new phone is asked page by page, and keeps each answer`() {
        val (holder, setup) = begin()
        assertEquals(SetupPage.Assistant, holder.current.setup.page)
        assertFalse(holder.current.setup.known)
        setup.handle(SetupIntent.Later())
        assertEquals(SetupPage.Voice, holder.current.setup.page)
        assertEquals(SetupNews.Offer, holder.current.setup.news)
        // Closed in the middle: the answered page does not come back.
        assertEquals(SetupPage.Voice, begin().first.current.setup.page)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `who had iCode before is asked nothing`() {
        val (holder) = begin { copy(web = web.copy(consent = DeviceInfoConsent.NotShared)) }
        assertNull(holder.current.setup.page)
        assertTrue(holder.current.setup.known)
    }

    @Test
    fun `one yes brings Linux, its tools and the agent, in order`() {
        val (holder, setup) = begin()
        setup.handle(SetupIntent.SetUpAgent())
        assertEquals(listOf<ICodeIntent>(RuntimeInstallReason.Initial.intent), sent)
        assertEquals(SetupWishes(tools = RuntimeTools.standard, agent = larp), holder.current.setup.wishes)
        holder.update { it.copy(runtime = RuntimeState.Ready("Ubuntu"), runtimeTools = RuntimeToolsState(installed = RuntimeInventory(emptySet()))) }
        assertTrue(sent.last() is ICodeIntent.ApplyRuntimeTools)
        val all = RuntimeInventory(RuntimeTools.all.filter { it.id in RuntimeTools.standard }.flatMap { it.packages }.toSet())
        holder.update { it.copy(runtimeTools = RuntimeToolsState(installed = all), codingAgents = CodingAgentsState(checked = true)) }
        assertEquals(CodingAgentIntent.InstallAgent(larp, update = false), sent.last())
        assertNull(holder.current.setup.wishes.tools)
        holder.update { it.copy(codingAgents = CodingAgentsState(checked = true, statuses = mapOf(larp to CodingAgentStatus(larp, installed = true)))) }
        assertEquals(CodingAgentIntent.ChooseAgent(larp), sent.last())
        holder.update { it.copy(codingAgents = it.codingAgents.copy(activeAgent = larp)) }
        assertFalse(holder.current.setup.wishes.any)
        assertEquals(SetupNews.Ready, holder.current.setup.news)
        assertEquals(4, sent.size)
    }

    @Test
    fun `the voice is brought beside it, and listens once it is here`() {
        val (holder, setup) = begin()
        setup.handle(SetupIntent.ListenHere(english, "hi"))
        assertEquals(listOf<ICodeIntent>(LocalModelIntent.Download(english)), sent)
        assertEquals(listOf("$english/hi"), heard)
        holder.update { it.copy(voice = it.voice.copy(localModels = LocalVoiceInventory(downloading = LocalModelDownloadState(english, error = "timeout")))) }
        assertEquals(1, sent.size)
        setup.handle(SetupIntent.Retry(SetupPart.Listening))
        assertEquals(2, sent.size)
        holder.update { it.copy(voice = it.voice.copy(localModels = LocalVoiceInventory(setOf(english, LocalModelCatalog.SMART_TURN_ID)))) }
        assertEquals("now", heard.last())
        assertNull(holder.current.setup.wishes.listening)
    }

    @Test
    fun `asked again after Linux failed, Linux is tried again`() {
        val (holder, setup) = begin { copy(runtime = RuntimeState.Failed("no space left on device", recoverable = true)) }
        setup.handle(SetupIntent.SetUpAgent())
        assertEquals(listOf(holder.current.runtimeInstallReason.intent), sent)
    }

    @Test
    fun `it goes on after a restart where it stopped`() {
        begin().second.handle(SetupIntent.SetUpAgent())
        sent.clear()
        val (holder) = begin { copy(runtime = RuntimeState.Ready("Ubuntu"), runtimeTools = RuntimeToolsState(installed = RuntimeInventory(emptySet()))) }
        assertEquals(larp, holder.current.setup.wishes.agent)
        assertTrue(sent.single() is ICodeIntent.ApplyRuntimeTools)
    }

    @Test
    fun `the user's own way goes before the setup's`() {
        val (holder, setup) = begin()
        setup.handle(SetupIntent.SetUpAgent())
        setup.heed(CodingAgentIntent.ChooseAgent(CodingAgentKind.Codex))
        assertNull(holder.current.setup.wishes.agent)
        setup.handle(SetupIntent.ListenHere(english))
        setup.heed(SpeechIntent.Use("s-1", SpeechWay.Listening))
        assertNull(holder.current.setup.wishes.listening)
        setup.handle(SetupIntent.ListenWithAndroid)
        assertEquals(SpeechIntent.Use(SpeechProvider.ANDROID, SpeechWay.Listening), sent.last())
        assertTrue(holder.current.setup.listeningAnswered)
    }

    @Test
    fun `who has their own model gets Linux and its tools, and is asked for it after a restart too`() {
        val (holder, setup) = begin()
        setup.handle(SetupIntent.SetUpModel(AssistantProviderKind.Ollama))
        val wished = SetupWishes(linux = true, tools = RuntimeTools.standard, model = AssistantProviderKind.Ollama)
        assertEquals(wished, holder.current.setup.wishes)
        assertEquals(wished, begin().first.current.setup.wishes)
        setup.handle(SetupIntent.SetUpAgent(CodingAgentKind.Codex))
        assertEquals(SetupWishes(tools = RuntimeTools.standard, agent = CodingAgentKind.Codex), holder.current.setup.wishes)
    }

    @Test
    fun `tools added while others install have their turn after them`() {
        val standard = RuntimeTools.all.filter { it.id in RuntimeTools.standard }
        val none = RuntimeToolsState(installed = RuntimeInventory(emptySet()))
        val (holder, setup) = begin { copy(runtime = RuntimeState.Ready("Ubuntu"), runtimeTools = none) }
        setup.handle(SetupIntent.AddTools(RuntimeTools.standard))
        assertEquals(RuntimeTools.standard, (sent.single() as ICodeIntent.ApplyRuntimeTools).chosen)
        holder.update { it.copy(runtimeTools = none.copy(work = RuntimeToolWork(RuntimeToolAction.Install, standard))) }
        setup.handle(SetupIntent.AddTools(setOf("cmake"), setOf("android-sdk-license")))
        assertEquals(RuntimeTools.standard + setOf("cmake", "android-sdk"), holder.current.setup.wishes.tools)
        assertEquals(1, sent.size)
        // Kept through a restart, with the licence the user accepted.
        assertEquals(setOf("android-sdk-license"), SetupStore(preferences).read()?.wishes?.licences)
        // The run says it goes on, then it is over: first the work is gone, then what it brought is known.
        holder.update { it.copy(runtimeTools = none.copy(work = RuntimeToolWork(RuntimeToolAction.Install, standard, completedIds = setOf("git")))) }
        holder.update { it.copy(runtimeTools = none) }
        holder.update { it.copy(runtimeTools = RuntimeToolsState(installed = RuntimeInventory(standard.flatMap { tool -> tool.packages }.toSet()))) }
        val next = sent.last() as ICodeIntent.ApplyRuntimeTools
        assertTrue("cmake" in next.chosen && "git" in next.chosen)
        assertEquals(setOf("android-sdk-license"), next.accepted)
        assertEquals(2, sent.size)
    }

    @Test
    fun `a run that was stopped is not begun again by itself`() {
        val none = RuntimeToolsState(installed = RuntimeInventory(emptySet()))
        val (holder, setup) = begin { copy(runtime = RuntimeState.Ready("Ubuntu"), runtimeTools = none) }
        setup.handle(SetupIntent.AddTools(setOf("curl")))
        holder.update { it.copy(runtimeTools = none.copy(work = RuntimeToolWork(RuntimeToolAction.Install, listOf(RuntimeTools.Curl)))) }
        holder.update { it.copy(runtimeTools = none) }
        assertEquals(1, sent.size)
        setup.handle(SetupIntent.Retry(SetupPart.Tools))
        assertTrue(sent.last() is ICodeIntent.ApplyRuntimeTools)
    }
}
