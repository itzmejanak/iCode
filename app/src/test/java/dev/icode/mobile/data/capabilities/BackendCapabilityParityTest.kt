package dev.icode.mobile.data.capabilities

import dev.icode.mobile.data.assistant.AssistantChatStore
import dev.icode.mobile.data.assistant.AssistantChats
import dev.icode.mobile.data.assistant.AssistantConnection
import dev.icode.mobile.data.assistant.AssistantEngine
import dev.icode.mobile.data.assistant.AssistantEvents
import dev.icode.mobile.data.assistant.AssistantPage
import dev.icode.mobile.data.assistant.AssistantProviders
import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.assistant.AssistantTurnRequest
import dev.icode.mobile.data.assistant.InMemoryPreferences
import dev.icode.mobile.data.assistant.SharedPreferencesAssistantProviderStore
import dev.icode.mobile.data.assistant.assistantProviderCapability
import dev.icode.mobile.data.assistant.tools.TestRuntime
import dev.icode.mobile.data.runtime.GuestCommand
import dev.icode.mobile.data.runtime.RuntimePackageInstaller
import dev.icode.mobile.data.runtime.RuntimeToolsCoordinator
import dev.icode.mobile.data.runtime.ToolSetups
import dev.icode.mobile.data.runtime.runtimeToolsCapability
import dev.icode.mobile.data.voice.speech.SpeechProviderStore
import dev.icode.mobile.data.voice.speech.SpeechProviders
import dev.icode.mobile.data.voice.speech.speechProviderCapability
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantModel
import dev.icode.mobile.domain.AssistantModelSpec
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.voice.SpokenReplies
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Structural contract test for Issue #62: guarantees registered [BackendCapabilities] expose
 * unique, vocabulary-registered tools, require explicit confirmation for persistent changes,
 * and operate directly on the same backend owners as the UI.
 */
class BackendCapabilityParityTest {
    @get:Rule val temp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val stateHolder = ICodeStateHolder()

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `registered capabilities expose unique vocabulary tools and enforce asksAlways on persistent mutations`() = runBlocking {
        val runtime = TestRuntime(temp.newFolder("rt"))
        val workspace = runtime.workspace

        val assistantStore = SharedPreferencesAssistantProviderStore(InMemoryPreferences(), { it }, { it })
        val chats = AssistantChats(AssistantChatStore(File(temp.root, "chats")))
        val page = AssistantPage(stateHolder, scope, chats)
        val engine = object : AssistantEngine {
            override val catalogue = emptyMap<AssistantProviderKind, List<AssistantModel>>()
            override fun model(kind: AssistantProviderKind, spec: AssistantModelSpec) = AssistantModel(spec.id)
            override suspend fun available(connection: AssistantConnection) = emptyList<AssistantModel>()
            override suspend fun run(turn: AssistantTurnRequest, events: AssistantEvents) = Unit
            override suspend fun compact(connection: AssistantConnection, model: AssistantModel, instructions: String, history: List<AssistantMessage>) = ""
            override suspend fun answer(connection: AssistantConnection, model: AssistantModel, instructions: String, request: String) = ""
        }
        val assistantProviders = AssistantProviders(stateHolder, scope, engine, assistantStore, page)

        val speechStore = SpeechProviderStore(InMemoryPreferences(), { it }, { it })
        val speechProviders = SpeechProviders(speechStore, stateHolder, scope) { null }
        var spoken = SpokenReplies.Off

        var installedPackages = setOf("git", "ca-certificates")
        val installer = RuntimePackageInstaller(
            scope = scope,
            runtimeReady = { true },
            readInstalled = { installedPackages },
            apt = { argv, _ ->
                if (argv.contains("install") && !argv.contains("-d")) {
                    installedPackages = installedPackages + argv.dropWhile { it != "--no-install-recommends" }.drop(1)
                }
                GuestCommand.Result(0, "", false)
            },
            setups = ToolSetups(emptyList(), temp.newFolder("receipts")),
        )
        val runtimeTools = RuntimeToolsCoordinator(stateHolder, scope, installer, File(temp.root, "offer")) { "" }
        installer.refresh()

        val registry = BackendCapabilities(
            listOf(
                assistantProviderCapability(assistantProviders),
                speechProviderCapability(speechProviders, spokenReplies = { spoken }, setSpokenReplies = { spoken = it }),
                runtimeToolsCapability(runtimeTools),
            ),
        )

        val tools = registry.all.flatMap { it.toolsFor(workspace, "c-1", AssistantStep()) }
        val setup = registry.toolsFor(workspace, "c-1", AssistantStep()).single()
        assertEquals("icode_setup", setup.name)
        assertEquals("a field of a tool must not be named as one of its own", emptyList<String>(), tools.flatMap { it.parameters }.map { it.name }.filter { it == SetupTool.AREA || it == SetupTool.ACT })
        val fields = tools.flatMap { it.parameters }.map { it.name }.toSet()
        assertEquals(fields, setup.parameters.map { it.name }.toSet() - SetupTool.AREA - SetupTool.ACT)
        assertEquals(tools.size, tools.map { it.name }.toSet().size)
        tools.forEach { tool ->
            assertNotNull("Tool ${tool.name} must be registered in AssistantToolName", AssistantToolName.of(tool.name))
            if (tool.kind == AssistantToolKind.Change) {
                assertTrue("Persistent mutation tool ${tool.name} must set asksAlways = true", tool.asksAlways)
            }
        }

        // Verify speech spoken_replies parity via shared capability.
        val saveSpeech = tools.single { it.name == AssistantToolName.SaveSpeechProvider.id }
        val spokenResult = saveSpeech.run(JSONObject().put("spoken_replies", "InBubble"))
        assertEquals(SpokenReplies.InBubble, spoken)
        assertTrue(spokenResult, spokenResult.contains("In the floating assistant"))

        // Verify runtime tools list + install parity AND licence boundary enforcement.
        val listRuntime = tools.single { it.name == AssistantToolName.ListRuntimeTools.id }
        val manageRuntime = tools.single { it.name == AssistantToolName.ManageRuntimeTools.id }
        assertTrue(listRuntime.run(JSONObject()).contains("curl"))

        val installed = manageRuntime.run(JSONObject().put("install", JSONArray().put("curl")))
        assertTrue(installed, installed.contains("Installed curl"))
        assertTrue("curl" in installedPackages)

        // Licensed tool is refused with clear UI licence guidance.
        var licenceRefused = false
        try {
            manageRuntime.run(JSONObject().put("install", JSONArray().put("android-sdk")))
        } catch (e: AssistantToolException) {
            licenceRefused = e.message.orEmpty().contains("licence")
        }
        assertTrue("Licensed runtime tool must enforce UI licence boundary", licenceRefused)
    }
}
