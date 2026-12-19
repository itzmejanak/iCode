package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AssistantChoice
import dev.icode.mobile.domain.AssistantEffort
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.AssistantModel
import dev.icode.mobile.domain.AssistantModelSpec
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.ICodeIntent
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Verifies Issue #62 equal-client parity on [AssistantProviders]: the user (via intents) and the
 * AI assistant (via [assistantProviderTools]) operate on the exact same backend owner, reflect
 * changes immediately in [ICodeStateHolder], enforce the same validation rules, never leak keys,
 * and require explicit confirmation on mutations.
 */
class AssistantProviderToolsTest {
    @get:Rule val temp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val stateHolder = ICodeStateHolder()
    private val store = SharedPreferencesAssistantProviderStore(InMemoryPreferences(), { "enc:$it" }, { it.removePrefix("enc:") })
    private val chats by lazy { AssistantChats(AssistantChatStore(File(temp.root, "chats"))) }
    private val page by lazy { AssistantPage(stateHolder, scope, chats) }
    private var remoteModels: List<AssistantModel> = listOf(
        AssistantModel("gpt-5", contextWindow = 400_000, images = true, known = true),
        AssistantModel("gpt-5-mini", contextWindow = 200_000, known = true),
    )

    private val engine = object : AssistantEngine {
        override val catalogue = mapOf(
            AssistantProviderKind.OpenAI to listOf(AssistantModel("gpt-5", contextWindow = 400_000, known = true)),
        )
        override fun model(kind: AssistantProviderKind, spec: AssistantModelSpec) =
            catalogue[kind]?.firstOrNull { it.id == spec.id } ?: AssistantModel(spec.id, spec.contextWindow, spec.maxOutput, images = spec.images, reasons = spec.reasoning)
        override suspend fun available(connection: AssistantConnection) = remoteModels
        override suspend fun run(turn: AssistantTurnRequest, events: AssistantEvents) = Unit
        override suspend fun compact(connection: AssistantConnection, model: AssistantModel, instructions: String, history: List<AssistantMessage>) = ""
        override suspend fun answer(connection: AssistantConnection, model: AssistantModel, instructions: String, request: String) = ""
    }

    private val providers by lazy { AssistantProviders(stateHolder, scope, engine, store, page) }
    private val listTool by lazy { ListAssistantProvidersTool(providers) }
    private val modelsTool by lazy { ListAssistantModelsTool(providers) }
    private val saveTool by lazy { SaveAssistantProviderTool(providers) }
    private val removeTool by lazy { RemoveAssistantProviderTool(providers) }

    @After
    fun tearDown() = scope.cancel()

    private fun run(tool: AssistantTool, args: JSONObject = JSONObject()): String = runBlocking { tool.run(args) }

    private fun refusal(tool: AssistantTool, args: JSONObject): String = try {
        run(tool, args)
        fail("expected AssistantToolException")
        ""
    } catch (e: AssistantToolException) {
        e.message.orEmpty()
    }

    @Test
    fun `assistant adds, lists, discovers models, updates, switches active model, and removes via shared owner without leaking keys`() {
        assertTrue(saveTool.asksAlways)
        assertTrue(removeTool.asksAlways)
        assertEquals(AssistantToolKind.Read, listTool.kind)
        assertEquals(AssistantToolKind.Read, modelsTool.kind)
        assertEquals(AssistantToolKind.Change, saveTool.kind)
        assertEquals(AssistantToolKind.Change, removeTool.kind)

        val addArgs = JSONObject()
            .put("kind", "OpenAI")
            .put("name", "Work OpenAI")
            .put("key", "sk-super-secret-value")
            .put("models", JSONArray().put("gpt-5"))
            .put("use_model", "gpt-5")

        val detail = saveTool.detail(addArgs)
        assertTrue(detail, detail.contains("Work OpenAI") && detail.contains("key: given") && !detail.contains("sk-super-secret-value"))

        val added = run(saveTool, addArgs)
        val saved = stateHolder.current.assistant.settings.providers.single()
        assertEquals("Work OpenAI", saved.name)
        assertTrue(saved.hasKey)
        assertEquals(AssistantChoice(saved.id, "gpt-5"), stateHolder.current.assistant.settings.choice)
        assertTrue(added, added.contains("Added Work OpenAI") && !added.contains("sk-super-secret-value"))

        // Listing never exposes API key and reflects UI snapshot state.
        val listed = run(listTool)
        assertTrue(listed, listed.contains(saved.id) && listed.contains("gpt-5 (active)") && listed.contains("key: set") && !listed.contains("sk-super-secret-value"))

        // Live remote model discovery runs through the exact same fetchAvailable path as the UI.
        val remote = run(modelsTool, JSONObject().put("id", saved.id).put("query", "mini"))
        assertTrue(remote, remote.contains("gpt-5-mini") && !remote.contains("- gpt-5 "))

        // Add model, set commit model, mode, and effort.
        val updated = run(
            saveTool,
            JSONObject()
                .put("id", saved.id)
                .put("add_models", JSONArray().put("gpt-5-mini"))
                .put("use_for_commits", "gpt-5-mini")
                .put("mode", "Plan")
                .put("effort", "High"),
        )
        assertTrue(updated, updated.contains("commit model set to gpt-5-mini"))
        val settings = stateHolder.current.assistant.settings
        assertEquals(AssistantChoice(saved.id, "gpt-5-mini"), settings.commitChoice)
        assertEquals(AssistantMode.Plan, settings.mode)
        assertEquals(AssistantEffort.High, settings.effort)

        // Removing updates UI snapshot and forgets key.
        val removed = run(removeTool, JSONObject().put("id", saved.id))
        assertTrue(removed, removed.contains("Removed Work OpenAI"))
        assertTrue(stateHolder.current.assistant.settings.providers.isEmpty())
        assertNull(store.connection(saved.id))
    }

    @Test
    fun `UI intent save is immediately visible to assistant tools and same validation rules apply`() = runBlocking {
        // User saves via UI intent.
        providers.save(
            ICodeIntent.SaveAssistantProvider(
                id = "",
                kind = AssistantProviderKind.Ollama,
                name = "Local Ollama",
                baseUrl = "http://127.0.0.1:11434",
                key = null,
                models = listOf(AssistantModelSpec("qwen2.5-coder")),
            ),
        )
        val listed = run(listTool)
        assertTrue(listed, listed.contains("Local Ollama") && listed.contains("qwen2.5-coder"))

        // Validation rules refuse invalid inputs identically to the UI form.
        assertEquals("Enter the API key", refusal(saveTool, JSONObject().put("kind", "OpenAI").put("models", JSONArray().put("gpt-5"))))
        assertEquals("Add at least one model", refusal(saveTool, JSONObject().put("kind", "Ollama")))
    }
}
