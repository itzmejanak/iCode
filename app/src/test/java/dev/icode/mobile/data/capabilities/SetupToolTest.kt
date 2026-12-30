package dev.icode.mobile.data.capabilities

import dev.icode.mobile.data.agents.AgentEventParser
import dev.icode.mobile.data.assistant.AssistantChatCodec
import dev.icode.mobile.data.assistant.AssistantChatStore
import dev.icode.mobile.data.assistant.AssistantChats
import dev.icode.mobile.data.assistant.AssistantGate
import dev.icode.mobile.data.assistant.AssistantPage
import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.data.assistant.AssistantQuestions
import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantTools
import dev.icode.mobile.data.assistant.engine.EngineHistory
import dev.icode.mobile.data.assistant.engine.EngineReply
import dev.icode.mobile.data.assistant.engine.EngineToolCall
import dev.icode.mobile.data.assistant.tools.TestRuntime
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AssistantAnswer
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantCode
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantPermissions
import dev.icode.mobile.domain.AssistantStepRules
import dev.icode.mobile.domain.AssistantStepStatus
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** iCode's setup tools behind one (docs/phone-control-steps.md, 5.9): each is asked about, told and answered as if it were called itself. */
class SetupToolTest {
    @get:Rule val temp = TemporaryFolder()

    private val stateHolder = ICodeStateHolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val chats by lazy { AssistantChats(AssistantChatStore(temp.newFolder("chats"))) }
    private val page by lazy { AssistantPage(stateHolder, scope, chats) }
    private val questions by lazy { AssistantQuestions(page) }
    private val runtime by lazy { TestRuntime(temp.newFolder("runtime")) }
    private val ran = mutableListOf<String>()
    private var sessions = 0

    @After fun stop() = scope.cancel()

    /** One of the tools as they are: a list reads, *control* is a command, the rest change what outlasts the chat and are always asked about. */
    private inner class Probe(override val name: String, act: String, override val parameters: List<AssistantParameter> = listOf(AssistantParameter("id", "Which one"))) : AssistantTool {
        override val kind = when (act) { "list", "available" -> AssistantToolKind.Read; "control" -> AssistantToolKind.Command; else -> AssistantToolKind.Change }
        override val asksAlways = kind == AssistantToolKind.Change
        override val description = "What $name does."
        override fun summary(arguments: JSONObject) = "$name of ${arguments.optString("id")}"
        override fun detail(arguments: JSONObject) = "In full: $name $arguments"
        override fun code(arguments: JSONObject) = listOf(AssistantCode("Text", "$name $arguments"))
        override fun reach(arguments: JSONObject) = if (kind == AssistantToolKind.Command) listOf(File(runtime.rootfs, "etc/hosts")) else emptyList()
        override fun command(arguments: JSONObject) = "run $name".takeIf { kind == AssistantToolKind.Command }
        override suspend fun run(arguments: JSONObject): String = "$name did $arguments".also { ran += it }
    }

    private val probes = SetupCall.entries.associateWith { Probe(it.tool.id, it.act) }
    private val setup = SetupTool.joined(probes.values.toList()).single()

    private fun asked(call: SetupCall, more: String = """"id":"x-1"""") = """{"area":"${call.area}","act":"${call.act}"${if (more.isEmpty()) "" else ",$more"}}"""

    private fun recorded(tool: AssistantTool, arguments: String): AssistantCall =
        EngineHistory.toReply(EngineReply("", calls = listOf(EngineToolCall("c1", tool.name, arguments))), mapOf(tool.name to tool)) { "c1" }.calls.single()

    /** What the user is asked before [tool] does it, null for nothing, and what the model reads back. */
    private suspend fun through(tool: AssistantTool, arguments: String, permission: AssistantPermission, answer: AssistantAnswer = AssistantAnswer.Allow): Pair<String?, String> {
        val call = recorded(tool, arguments)
        val gate = AssistantGate(tool, runtime.workspace, chats, page, questions, runtime.root.path, "s${++sessions}", { permission }, { call }) { _, _ -> }
        val run = scope.async { runCatching { gate.run(JSONObject(arguments)) }.fold({ it }, { "refused: ${it.message}" }) }
        var card: String? = null
        while (!run.isCompleted) {
            stateHolder.current.assistant.approval?.let {
                card = "${AssistantPermissions.question(it, "Home")} ${it.call.summary} · ${it.call.kind} · ${it.call.known} · ${it.call.command} · ${it.detail} · ${it.code} · ${it.reach} · ${it.always}"
                questions.answer(call.id, answer)
            }
            Thread.sleep(1)
        }
        return card to run.await()
    }

    @Test fun `every setup tool asks what it asked before, in every mode, and does the same`() = runBlocking {
        var cards = 0
        for (permission in AssistantPermission.entries) for ((call, tool) in probes) for (answer in listOf(AssistantAnswer.Allow, AssistantAnswer.Deny)) {
            val direct = through(tool, """{"id":"x-1"}""", permission, answer)
            val handed = through(setup, asked(call), permission, answer)
            assertEquals("$call, $permission: the card", direct.first, handed.first)
            // A list says more: what the others take.
            assertEquals("$call, $permission: the answer", direct.second, handed.second.substringBefore("\n\n"))
            if (handed.first != null) cards++
            assertEquals("$call: a change is asked about in every mode", true, tool.kind != AssistantToolKind.Change || handed.first?.endsWith("true") == true)
        }
        assertTrue("some asked, and not all: $cards", cards in 1 until probes.size * AssistantPermission.entries.size * 2)
    }

    @Test fun `what nobody does is said before anything is asked or done`() = runBlocking {
        suspend fun refused(arguments: String) = through(setup, arguments, AssistantPermission.AskFirst).also { assertNull("no card", it.first) }.second
        assertEquals("refused: area is one of models, speech, mcp, languages, runtime, rules, phone", refused("{}"))
        assertEquals("refused: area is one of models, speech, mcp, languages, runtime, rules, phone", refused("""{"area":"wifi","act":"list"}"""))
        assertEquals("refused: In rules, act is one of list, save", refused("""{"area":"rules","act":"remove"}"""))
        assertEquals("refused: In mcp, act is one of list, save, remove", refused("""{"area":"mcp"}"""))
        assertEquals("refused: mcp save does not take colour, speed, only id", refused(asked(SetupCall.McpSave, """"id":"x","colour":"red","speed":2""")))
        assertEquals(emptyList<String>(), ran)
        assertEquals("fields left empty are not meant", """save_mcp_server did {"id":"x"}""", through(setup, """{"area":" MCP ","act":"Save","id":"x","colour":"","speed":null,"args":[],"env":{}}""", AssistantPermission.FullAccess).second)
        val bad = recorded(setup, """{"area":"wifi"}""")
        assertEquals(listOf("Look at iCode's settings", AssistantToolKind.Read, "icode_setup"), listOf(bad.summary, bad.kind, bad.known))
    }

    @Test fun `a list tells what the area's other acts take, and no other area's`() = runBlocking {
        val fields = listOf(
            AssistantParameter("id", "The server's id"), AssistantParameter("args", "Its words", AssistantParameterType.Items(AssistantParameterType.Text), required = false),
            AssistantParameter("way", "How", AssistantParameterType.Choice(listOf("a", "b")), required = false), AssistantParameter("on", "", AssistantParameterType.Boolean, required = false),
            AssistantParameter("env", "By name", AssistantParameterType.Fields(emptyList(), more = AssistantParameterType.Text), required = false), AssistantParameter("speed", "Of it", AssistantParameterType.Number, required = false),
        )
        val tool = SetupTool.joined(listOf(Probe("list_mcp_servers", "list", emptyList()), Probe("save_mcp_server", "save", fields), Probe("get_agent_policy", "list", listOf(AssistantParameter("part", "Which", required = false))), Probe("set_agent_policy", "save"))).single()
        assertEquals(
            "list_mcp_servers did {}\n\nicode_setup (area mcp, act save): What save_mcp_server does.\n- id (needed): The server's id\n- args (a list): Its words\n- way (one of a, b): How\n" +
                "- on (true or false): \n- env (an object): By name\n- speed (a number): Of it",
            tool.run(JSONObject(asked(SetupCall.McpList, ""))),
        )
        assertEquals(
            "get_agent_policy did {}\n\nicode_setup (area rules, act list) also takes:\n- part: Which\n\nicode_setup (area rules, act save): What set_agent_policy does.\n- id (needed): Which one",
            tool.run(JSONObject(asked(SetupCall.RulesList, ""))),
        )
        assertEquals("only what is offered is told of", listOf("mcp", "rules"), (tool.parameters.first { it.name == "area" }.type as AssistantParameterType.Choice).values)
    }

    @Test fun `a mode that changes nothing gets the lists alone`() = runBlocking {
        val reading = AssistantTools.offered(AssistantMode.Plan, setup)!!
        assertEquals(AssistantToolKind.Read, reading.kind)
        assertEquals(listOf("list", "available"), (reading.parameters.first { it.name == "act" }.type as AssistantParameterType.Choice).values)
        assertFalse(reading.description, "changed" in reading.description)
        assertEquals("In mcp, act is one of list", runCatching { reading.run(JSONObject(asked(SetupCall.McpSave))) }.exceptionOrNull()?.message)
        assertEquals("nor is a change told of", "list_mcp_servers did {\"id\":\"x-1\"}\n\nicode_setup (area mcp, act list) also takes:\n- id (needed): Which one", reading.run(JSONObject(asked(SetupCall.McpList))))
        assertNull("nothing to read, nothing offered", AssistantTools.offered(AssistantMode.Plan, SetupTool.joined(listOf(probes.getValue(SetupCall.McpSave))).single()))
        assertTrue(AssistantTools.offered(AssistantMode.Code, setup) === setup)
    }

    @Test fun `the chat says what was done, not that settings were used`() {
        fun step(call: AssistantCall) = AssistantEntry.Step(call.id, call, AssistantStepStatus.Done, null)
        val lists = listOf(SetupCall.McpList, SetupCall.McpList, SetupCall.RulesSave).map { recorded(setup, asked(it)) }
        assertEquals("Listed the MCP servers 2 times, updated the assistant rules", AssistantStepRules.summary(lists.map(::step)))
        assertEquals("list_mcp_servers of x-1", AssistantStepRules.summary(lists.take(1).map(::step)))
        val kept = AssistantChatCodec.decode(temp.root, AssistantChatCodec.encode(temp.root, AssistantMessage.Reply("", lists))) as AssistantMessage.Reply
        assertEquals("also once the chat is opened again", lists, kept.calls)
        val agents = AgentEventParser.buildToolCall("c1", "mcp__icode__icode_setup", Json.parseToJsonElement(asked(SetupCall.McpList)).jsonObject, "", toolLookup = { setup.takeIf { tool -> tool.name == it } })
        assertEquals("a coding agent's too", listOf("list_mcp_servers", "list_mcp_servers of x-1", AssistantToolKind.Read), listOf(agents.known, agents.summary, agents.kind))
        assertEquals("another tool did it itself", "phone_see", AssistantCall("c", "phone_see", "", "", AssistantToolKind.Read).known)
    }

    @Test fun `the capabilities' tools come as one, and what is no setup stays by itself`() {
        val other = Probe("find_definition", "list")
        val capabilities = BackendCapabilities(listOf(capability("a", "A") { _, _, _ -> listOf(probes.getValue(SetupCall.LanguagesList), other) })) + capability("b", "B") { _, _, _ -> listOf(probes.getValue(SetupCall.McpList)) }
        val offered = capabilities.toolsFor(runtime.workspace, "c", AssistantStep())
        assertEquals(listOf("find_definition", "icode_setup"), offered.map { it.name })
        assertTrue(offered.last().description, "MCP servers (list); languages, language servers (list)" in offered.last().description)
        assertEquals("without any there is none", listOf("find_definition"), SetupTool.joined(listOf(other)).map { it.name })
        assertEquals("each has one place", SetupCall.entries.size, SetupCall.entries.map { it.area to it.act }.toSet().size)
        assertEquals(19, SetupCall.entries.map { it.tool }.toSet().size)
        assertEquals(AssistantToolName.Setup, AssistantToolName.of(setup.name))
    }

    @Test fun `no text sends a model to a tool that is behind this one`() {
        val old = (SetupCall.entries - SetupCall.PhoneList).map { it.tool.id }
        val named = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }.walkTopDown().filter { it.extension == "kt" }
            .associate { file -> file.invariantSeparatorsPath.substringAfter("dev/icode/mobile/") to file.readText().let { text -> old.filter { it in text } } }.filterValues { it.isNotEmpty() }
        assertEquals("the names are kept for old chats and for the words of what was done, nowhere else", mapOf("domain/AssistantToolName.kt" to old.toSet()), named.mapValues { it.value.toSet() })
    }

    @Test fun `a field that two tools take by one name has one type`() {
        fun type(vararg types: AssistantParameterType) = SetupTool.joined(
            types.mapIndexed { index, type -> Probe(listOf("list_mcp_servers", "get_agent_policy")[index], "list", listOf(AssistantParameter("kind", "", type))) },
        ).single().parameters.single { it.name == "kind" }.also { assertFalse("none is needed for every act", it.required) }.type
        val a = AssistantParameterType.Choice(listOf("a", "b"))
        assertEquals(a, type(a, a))
        assertEquals(AssistantParameterType.Choice(listOf("a", "b", "c")), type(a, AssistantParameterType.Choice(listOf("b", "c"))))
        assertEquals(AssistantParameterType.Text, type(a, AssistantParameterType.Text))
    }

}
