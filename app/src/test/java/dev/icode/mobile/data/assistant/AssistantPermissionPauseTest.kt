package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.assistant.tools.AssistantWorkspace
import dev.icode.mobile.data.assistant.tools.TestRuntime
import dev.icode.mobile.data.git.CliGitService
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.data.workspace.WorkspaceRoot
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantModel
import dev.icode.mobile.domain.AssistantModelSpec
import dev.icode.mobile.domain.AssistantPause
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.SystemPermission
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AssistantPermissionPauseTest {
    @get:Rule val temp = TemporaryFolder()

    private val stateHolder = ICodeStateHolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val providers = SharedPreferencesAssistantProviderStore(InMemoryPreferences(), { it }, { it })
    private val runtime by lazy { TestRuntime(temp.newFolder("runtime")) }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `missing Storage permission pauses in-place and retries seamlessly when granted`() = runBlocking {
        var hasStorage = false
        val sharedFile = File(runtime.shared, "Download/crash.log").apply { parentFile?.mkdirs(); writeText("OOM at line 42") }
        val resultHolder = arrayOfNulls<String>(1)

        val readPhoneTool = object : AssistantTool {
            override val name = "read_phone"
            override val description = "Read a shared phone file"
            override val parameters = emptyList<AssistantParameter>()
            override val kind = AssistantToolKind.Read
            override fun summary(arguments: JSONObject) = "Read crash.log"
            override suspend fun run(arguments: JSONObject): String {
                val resolved = AssistantWorkspace(runtime.root, runtime.paths) { hasStorage }.existingFile("/sdcard/Download/crash.log")
                return resolved.readText()
            }
        }

        val coordinator = startCoordinator(
            storageAccess = { hasStorage },
            tools = listOf(readPhoneTool),
            script = { turn, events ->
                val call = AssistantCall("call-1", "read_phone", "{}", "Read crash.log", AssistantToolKind.Read)
                events.replied(AssistantMessage.Reply("", calls = listOf(call)))
                events.calling(call)
                val out = turn.tools.single { it.name == "read_phone" }.run(JSONObject())
                resultHolder[0] = out
                events.answered(AssistantResult(call.id, call.tool, out, failed = false))
                events.replied(AssistantMessage.Reply("Read: $out"))
            },
        )

        coordinator.handle(ICodeIntent.SendAssistantMessage("Read crash.log"))
        awaitState { it.assistant.pause?.permission == SystemPermission.Storage }
        val pause = stateHolder.current.assistant.pause!!
        assertEquals(AssistantPause.Kind.Permission, pause.kind)
        assertTrue(stateHolder.current.assistant.asking)

        // Returning without granting keeps the pause open so the user can retry or tap Not now.
        coordinator.permissionResolved(SystemPermission.Storage, granted = false)
        delay(50)
        assertEquals(SystemPermission.Storage, stateHolder.current.assistant.pause?.permission)

        // Granting All Files Access resumes the exact same tool call and reads the file cleanly.
        hasStorage = true
        coordinator.permissionResolved(SystemPermission.Storage, granted = true)
        awaitState { !it.assistant.running && it.assistant.messages.any { m -> m is AssistantMessage.Reply && m.text.contains("OOM at line 42") } }
        assertNull(stateHolder.current.assistant.pause)
        assertEquals("OOM at line 42", resultHolder[0])
        assertTrue(sharedFile.exists())
    }

    @Test
    fun `declining an InstallApps permission pause fails the tool cleanly without killing the turn`() = runBlocking {
        var sawError: String? = null
        val installTool = object : AssistantTool {
            override val name = "install_built_app"
            override val description = "Install built app"
            override val parameters = emptyList<AssistantParameter>()
            override val kind = AssistantToolKind.Read
            override fun summary(arguments: JSONObject) = "Build & Run"
            override suspend fun run(arguments: JSONObject): String {
                throw AssistantPermissionNeededException(SystemPermission.InstallApps, "Allow iCode to install the APK it builds.")
            }
        }

        val coordinator = startCoordinator(
            storageAccess = { true },
            tools = listOf(installTool),
            script = { turn, events ->
                val call = AssistantCall("call-2", "install_built_app", "{}", "Build & Run", AssistantToolKind.Read)
                events.replied(AssistantMessage.Reply("", calls = listOf(call)))
                events.calling(call)
                val out = try {
                    turn.tools.single { it.name == "install_built_app" }.run(JSONObject())
                } catch (e: AssistantToolException) {
                    sawError = e.message
                    events.answered(AssistantResult(call.id, call.tool, e.message.orEmpty(), failed = true))
                    "declined"
                }
                events.replied(AssistantMessage.Reply("Okay, $out"))
            },
        )

        coordinator.handle(ICodeIntent.SendAssistantMessage("Install the app"))
        awaitState { it.assistant.pause?.permission == SystemPermission.InstallApps }
        coordinator.handle(ICodeIntent.DeclineAssistantPause)
        awaitState { !it.assistant.running }

        assertNull(stateHolder.current.assistant.pause)
        assertNull(stateHolder.current.assistant.failure)
        assertEquals("Install apps was not granted.", sawError)
        assertFalse(sawError.orEmpty().contains("Settings"))
    }

    private suspend fun startCoordinator(
        storageAccess: () -> Boolean,
        tools: List<AssistantTool>,
        script: suspend (AssistantTurnRequest, AssistantEvents) -> Unit,
    ): AssistantCoordinator {
        providers.saveProvider("", AssistantProviderKind.OpenAI, "OpenAI", null, "sk-test", listOf(AssistantModelSpec("gpt-5")))
        providers.setPermission(AssistantPermission.FullAccess)
        val engine = object : AssistantEngine {
            override val catalogue = mapOf(AssistantProviderKind.OpenAI to listOf(AssistantModel("gpt-5", 100_000, known = true)))
            override fun model(kind: AssistantProviderKind, spec: AssistantModelSpec) = AssistantModel(spec.id, 100_000)
            override suspend fun available(connection: AssistantConnection) = emptyList<AssistantModel>()
            override suspend fun run(turn: AssistantTurnRequest, events: AssistantEvents) = script(turn, events)
            override suspend fun compact(connection: AssistantConnection, model: AssistantModel, instructions: String, history: List<AssistantMessage>) = ""
            override suspend fun answer(connection: AssistantConnection, model: AssistantModel, instructions: String, request: String) = ""
        }
        val coordinator = AssistantCoordinator(
            stateHolder = stateHolder,
            scope = scope,
            engine = engine,
            providers = providers,
            chats = AssistantChats(AssistantChatStore(temp.newFolder("chats"))),
            tools = { _, _, _ -> tools },
            activeRoot = { runtime.root.path },
            describe = { WorkspaceRoot("app", it, "/workspace/app") },
            paths = runtime.paths,
            attachments = { openText -> AssistantAttachments({ error("unused") }, { bytes -> bytes }, openText, readText = { error("unused") }) },
            git = { _, _ -> CliGitService.CommandResult(0, "", "") },
            storageAccess = storageAccess,
        )
        coordinator.start()
        awaitState { it.assistant.settings.ready && it.assistant.catalogue.isNotEmpty() }
        coordinator.handle(ICodeIntent.OpenAssistant(inWorkspace = true))
        awaitState { it.assistant.opened }
        return coordinator
    }

    private suspend fun awaitState(predicate: (dev.icode.mobile.domain.ICodeSnapshot) -> Boolean) {
        withTimeout(5_000) {
            while (!predicate(stateHolder.current)) delay(10)
        }
    }
}
