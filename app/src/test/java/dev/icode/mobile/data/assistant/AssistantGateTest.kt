package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.assistant.tools.TestRuntime
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AssistantAnswer
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantElsewhere
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantPermissions
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.phone.ControlTier
import dev.icode.mobile.domain.phone.PhonePolicyCategory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * An act in an app on the phone asks about the app, as a folder outside does (docs/voice-and-phone-control.md);
 * an MCP server's tool asks about its server the same way (docs/assistant-and-mcp.md), and a command in the
 * user's own terminal tab about that tab — in the chat's own, as a command; a change to the MCP
 * servers asks every time, in every mode.
 */
class AssistantGateTest {
    @get:Rule val temp = TemporaryFolder()

    private val stateHolder = ICodeStateHolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val chats by lazy { AssistantChats(AssistantChatStore(temp.newFolder("chats"))) }
    private val page by lazy { AssistantPage(stateHolder, scope, chats) }
    private val questions by lazy { AssistantQuestions(page) }
    private val runtime by lazy { TestRuntime(temp.newFolder("runtime")) }
    private var permission = AssistantPermission.AskFirst
    private val tap = AssistantCall("c1", "phone_tap", "{}", "Tap [2] “Send”", AssistantToolKind.Change)
    private val ran = mutableListOf<String>()
    private var elsewhere: AssistantElsewhere? = AssistantElsewhere("WhatsApp", AssistantPermissions.appRoot("com.whatsapp"), AssistantElsewhere.Kind.App)

    private val actor = object : AssistantTool, AssistantPlaceActor {
        override val name = "phone_tap"
        override val description = "Taps"
        override val parameters = emptyList<AssistantParameter>()
        override val kind = AssistantToolKind.Change
        override val buildsOn = "phone"
        override fun summary(arguments: JSONObject) = "Tap [2] “Send”"
        override fun place(arguments: JSONObject) = elsewhere
        override suspend fun run(arguments: JSONObject): String = "Tapped".also { ran += it }
    }

    private fun gate(session: String = "s1") =
        AssistantGate(actor, runtime.workspace, chats, page, questions, runtime.root.path, session, { permission }, { tap }) { _, _ -> }

    @After fun stop() = scope.cancel()

    private fun until(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "Timed out" }
            Thread.sleep(5)
        }
    }

    @Test fun `an act asks about its app, and Allow in it answers the chat's later acts there`() = runBlocking {
        val first = scope.async { gate().run(JSONObject()) }
        until { stateHolder.current.assistant.approval != null }
        val approval = stateHolder.current.assistant.approval!!
        assertEquals("the engine sees through the gate what an act builds on", "phone", gate().buildsOn)
        assertEquals("WhatsApp", approval.reach!!.place?.name)
        assertEquals(listOf("app:com.whatsapp"), approval.reach!!.roots)
        assertEquals("Act in WhatsApp?", AssistantPermissions.question(approval, "Home"))
        assertEquals("Allow in WhatsApp", AssistantPermissions.allowIn(approval, "Home"))
        assertEquals("Allow Once", AssistantPermissions.allowOnce(approval))
        questions.answer("c1", AssistantAnswer.AllowInChat)
        assertEquals("Tapped", first.await())
        assertEquals("Tapped", gate().run(JSONObject()))
        assertEquals(2, ran.size)
    }

    /** A tool that needs the screen: with phone control on, and only then, it is known which app it acts in. */
    private inner class ScreenTool(val on: MutableStateFlow<Boolean>) : AssistantTool by actor, AssistantPlaceActor {
        override fun place(arguments: JSONObject) = elsewhere.takeIf { on.value }
        override fun ready() { if (!on.value) throw PhoneControlNeededException { on.first { it } } }
        override suspend fun run(arguments: JSONObject): String { ready(); return actor.run(arguments) }
    }

    private fun screenGate(on: MutableStateFlow<Boolean>, session: String) =
        AssistantGate(ScreenTool(on), runtime.workspace, chats, page, questions, runtime.root.path, session, { permission }, { tap }) { _, _ -> }

    @Test fun `a call that needs the screen waits until phone control is on, then asks about its app`() = runBlocking {
        val on = MutableStateFlow(false)
        val call = scope.async { screenGate(on, "phone").run(JSONObject()) }
        until { stateHolder.current.assistant.pause != null }
        val pause = stateHolder.current.assistant.pause!!
        assertEquals("Phone Control is off" to "Turn On", pause.kind.question to pause.kind.proceed)
        assertNull("nothing else is asked before it can run", stateHolder.current.assistant.approval)
        assertTrue(ran.isEmpty())
        on.value = true
        until { stateHolder.current.assistant.approval != null }
        assertNull(stateHolder.current.assistant.pause)
        assertEquals("WhatsApp", stateHolder.current.assistant.approval!!.reach!!.place?.name)
        questions.answer("c1", AssistantAnswer.Allow)
        assertEquals("Tapped", withTimeout(5_000) { call.await() })
        assertEquals(1, ran.size)
    }

    @Test fun `Not now to phone control holds for the turn, and the next turn may ask again`() = runBlocking {
        val on = MutableStateFlow(false)
        val gate = screenGate(on, "phone-off")
        val first = scope.async { runCatching { gate.run(JSONObject()) } }
        until { stateHolder.current.assistant.pause != null }
        questions.declinePause()
        val refusal = withTimeout(5_000) { first.await() }.exceptionOrNull()
        assertTrue("$refusal", refusal is AssistantToolException && "keeps Phone Control off" in refusal.message.orEmpty())
        val again = withTimeout(5_000) { runCatching { gate.run(JSONObject()) } }.exceptionOrNull()
        assertEquals("not asked twice in one turn", refusal!!.message, again?.message)
        assertNull(stateHolder.current.assistant.pause)
        questions.clear()
        val next = scope.async { runCatching { gate.run(JSONObject()) } }
        until { stateHolder.current.assistant.pause != null }
        questions.clear()
        assertTrue("a stopped turn waits no longer", withTimeout(5_000) { runCatching { next.await() } }.let { it.isFailure || it.getOrThrow().isFailure })
        assertNull(stateHolder.current.assistant.pause)
        assertTrue(ran.isEmpty())
    }

    @Test fun `a call whose fields are misnamed is refused before the user is asked about it`() = runBlocking {
        val named = object : AssistantTool by actor, AssistantPlaceActor by (actor as AssistantPlaceActor) {
            override val parameters = listOf(AssistantParameter("act", "What to do"))
        }
        val gate = AssistantGate(named, runtime.workspace, chats, page, questions, runtime.root.path, "misnamed", { permission }, { tap }) { _, _ -> }
        val refusal = withTimeout(5_000) { runCatching { gate.run(JSONObject("""{"action":"tap"}""")) } }.exceptionOrNull()
        assertTrue("$refusal", refusal is AssistantToolException && "needs “act”" in refusal.message.orEmpty())
        assertNull(stateHolder.current.assistant.approval)
        assertTrue(ran.isEmpty())
    }

    @Test fun `Deny tells the model it may not act in the app, Auto in workspace asks too, and Full access asks nothing`() = runBlocking {
        permission = AssistantPermission.AutoInWorkspace
        val denied = scope.async { runCatching { gate("s2").run(JSONObject()) } }
        until { stateHolder.current.assistant.approval != null }
        questions.answer("c1", AssistantAnswer.Deny)
        val refusal = denied.await().exceptionOrNull()
        assertTrue(refusal is AssistantToolException && refusal.message == "The user did not allow acting in WhatsApp")
        assertTrue(ran.isEmpty())
        permission = AssistantPermission.FullAccess
        assertEquals("Tapped", gate("s3").run(JSONObject()))
    }

    @Test fun `a server's tool asks to use the server, and one set to run asks nothing`() = runBlocking {
        elsewhere = AssistantElsewhere("GitHub", AssistantPermissions.serverRoot("m-1"), AssistantElsewhere.Kind.Server)
        val asked = scope.async { runCatching { gate("s4").run(JSONObject()) } }
        until { stateHolder.current.assistant.approval != null }
        val approval = stateHolder.current.assistant.approval!!
        assertEquals(listOf("mcp:m-1"), approval.reach!!.roots)
        assertEquals("Use GitHub?", AssistantPermissions.question(approval, "Home"))
        assertEquals("Allow in GitHub", AssistantPermissions.allowIn(approval, "Home"))
        questions.answer("c1", AssistantAnswer.Deny)
        val refusal = asked.await().exceptionOrNull()
        assertTrue(refusal is AssistantToolException && refusal.message == "The user did not allow using GitHub")
        // The user's Runs: no place to ask about, in any mode.
        elsewhere = null
        assertEquals("Tapped", gate("s5").run(JSONObject()))
    }

    @Test fun `a command in the user's terminal tab asks to use it`() = runBlocking {
        elsewhere = AssistantElsewhere("bash 2", AssistantPermissions.terminalRoot("session-4"), AssistantElsewhere.Kind.Terminal)
        val asked = scope.async { runCatching { gate("s6").run(JSONObject()) } }
        until { stateHolder.current.assistant.approval != null }
        val approval = stateHolder.current.assistant.approval!!
        assertEquals(listOf("terminal:session-4"), approval.reach!!.roots)
        assertEquals("Use your terminal bash 2?", AssistantPermissions.question(approval, "Home"))
        assertEquals("Allow in bash 2", AssistantPermissions.allowIn(approval, "Home"))
        questions.answer("c1", AssistantAnswer.Deny)
        val refusal = asked.await().exceptionOrNull()
        assertTrue(refusal is AssistantToolException && refusal.message == "The user did not allow using their terminal bash 2")
    }

    /** A tool of [kind] that runs in a place it may not name, gated as [placeless] without one, or asked [always]. */
    private fun gated(kind: AssistantToolKind, placeless: AssistantToolKind = AssistantToolKind.Read, always: Boolean = false, session: String) =
        AssistantGate(
            object : AssistantTool, AssistantPlaceActor {
                override val name = "run_command"
                override val description = "Runs"
                override val parameters = emptyList<AssistantParameter>()
                override val kind = kind
                override val asksAlways = always
                override val placeless = placeless
                override fun summary(arguments: JSONObject) = "Run `ls`"
                override fun place(arguments: JSONObject): AssistantElsewhere? = null
                override suspend fun run(arguments: JSONObject): String = "Ran".also { ran += it }
            },
            runtime.workspace, chats, page, questions, runtime.root.path, session, { permission }, { tap.copy(kind = kind) },
        ) { _, _ -> }

    @Test fun `a command in the chat's own tab asks as a command, and Auto in workspace runs it`() = runBlocking {
        val asked = scope.async { gated(AssistantToolKind.Command, placeless = AssistantToolKind.Command, session = "s7").run(JSONObject()) }
        until { stateHolder.current.assistant.approval != null }
        val approval = stateHolder.current.assistant.approval!!
        assertEquals(null, approval.reach)
        assertEquals("Run this command?", AssistantPermissions.question(approval, "Home"))
        questions.answer("c1", AssistantAnswer.Allow)
        assertEquals("Ran", asked.await())
        permission = AssistantPermission.AutoInWorkspace
        assertEquals("Ran", gated(AssistantToolKind.Command, placeless = AssistantToolKind.Command, session = "s8").run(JSONObject()))
    }

    @Test fun `a change that outlasts the chat asks in Full access too, with no Allow in`() = runBlocking {
        permission = AssistantPermission.FullAccess
        repeat(2) {
            val asked = scope.async { gated(AssistantToolKind.Change, always = true, session = "s9").run(JSONObject()) }
            until { stateHolder.current.assistant.approval != null }
            val approval = stateHolder.current.assistant.approval!!
            assertTrue(approval.always)
            assertEquals("Make this change?", AssistantPermissions.question(approval, "Home"))
            assertEquals(null, AssistantPermissions.allowIn(approval, "Home"))
            assertEquals("Allow", AssistantPermissions.allowOnce(approval))
            questions.answer("c1", AssistantAnswer.Allow)
            assertEquals("Ran", asked.await())
            until { stateHolder.current.assistant.approval == null }
        }
        assertEquals(2, ran.size)
    }

    @Test fun `phone control policy tier Never blocks and Confirm asks even under Full access`() = runBlocking {
        permission = AssistantPermission.FullAccess
        val clipboardRead = object : AssistantTool {
            override val name = "phone_clipboard"
            override val description = "Clipboard"
            override val parameters = emptyList<AssistantParameter>()
            override val kind = AssistantToolKind.Read
            override fun summary(arguments: JSONObject) = "Read clipboard"
            override suspend fun run(arguments: JSONObject) = "secret-len".also { ran += it }
        }
        val neverPolicy = AgentPolicy(phoneTiers = PhonePolicyCategory.defaults() + (PhonePolicyCategory.ClipboardRead to ControlTier.Never))
        val neverGate = AssistantGate(clipboardRead, runtime.workspace, chats, page, questions, runtime.root.path, "s10", { permission }, { tap.copy(tool = "phone_clipboard") }, { neverPolicy }) { _, _ -> }
        val denied = runCatching { neverGate.run(JSONObject().put("action", "get")) }.exceptionOrNull()
        assertTrue(denied is AssistantToolException && denied.message!!.startsWith("[PERMISSION_DENIED]"))
        assertTrue(ran.isEmpty())

        val confirmPolicy = AgentPolicy(phoneTiers = PhonePolicyCategory.defaults() + (PhonePolicyCategory.ClipboardRead to ControlTier.Confirm))
        val confirmGate = AssistantGate(clipboardRead, runtime.workspace, chats, page, questions, runtime.root.path, "s11", { permission }, { tap.copy(tool = "phone_clipboard", kind = AssistantToolKind.Read) }, { confirmPolicy }) { _, _ -> }
        val asked = scope.async { confirmGate.run(JSONObject().put("action", "get")) }
        until { stateHolder.current.assistant.approval != null }
        assertTrue(stateHolder.current.assistant.approval!!.always)
        questions.answer("c1", AssistantAnswer.Allow)
        assertEquals("secret-len", asked.await())
        assertEquals(listOf("secret-len"), ran)
    }

    @Test fun `destructive phone_package_ops actions always force confirmation even under FullAccess and Free tier`() = runBlocking {
        permission = AssistantPermission.FullAccess
        val pkgTool = object : AssistantTool {
            override val name = "phone_package_ops"
            override val description = "Package ops"
            override val parameters = emptyList<AssistantParameter>()
            override val kind = AssistantToolKind.Change
            override fun summary(arguments: JSONObject) = "Uninstall com.example.test"
            override suspend fun run(arguments: JSONObject) = "opened".also { ran += it }
        }
        val freePolicy = AgentPolicy(phoneTiers = PhonePolicyCategory.defaults() + (PhonePolicyCategory.PackageManagement to ControlTier.Free))
        val gate = AssistantGate(pkgTool, runtime.workspace, chats, page, questions, runtime.root.path, "s12", { permission }, { tap.copy(tool = "phone_package_ops") }, { freePolicy }) { _, _ -> }
        val job = scope.async { gate.run(JSONObject().put("action", "uninstall").put("package_name", "com.example.test")) }
        until { stateHolder.current.assistant.approval != null }
        assertTrue(stateHolder.current.assistant.approval!!.always)
        questions.answer("c1", AssistantAnswer.Allow)
        assertEquals("opened", job.await())
    }

    /** What it came to; one that asks again and is not answered fails here instead of waiting for ever. */
    private suspend fun <T> Deferred<T>.done(): T = withTimeout(5_000L) { await() }

    /** The phone tool [name], run with [arguments] in Full access with [tier] for [category]: its answer, or "asked" when the user would be. */
    private fun outcome(name: String, category: PhonePolicyCategory, tier: ControlTier, vararg arguments: Pair<String, Any>): String = runBlocking {
        permission = AssistantPermission.FullAccess
        val tool = object : AssistantTool {
            override val name = name
            override val description = name
            override val parameters = emptyList<AssistantParameter>()
            override val kind = AssistantToolKind.Change
            override fun summary(arguments: JSONObject) = name
            override suspend fun run(arguments: JSONObject) = "ran"
        }
        val policy = AgentPolicy(phoneTiers = PhonePolicyCategory.entries.associateWith { ControlTier.Free } + (category to tier))
        val gate = AssistantGate(tool, runtime.workspace, chats, page, questions, runtime.root.path, "needs", { permission }, { tap.copy(tool = name) }, { policy }) { _, _ -> }
        val answer = scope.async { runCatching { gate.run(JSONObject(arguments.toMap())) }.fold({ it }, { it.message.orEmpty() }) }
        until { answer.isCompleted || stateHolder.current.assistant.approval != null }
        if (!answer.isCompleted) { questions.answer("c1", AssistantAnswer.Deny); answer.done(); "asked" } else answer.done()
    }

    @Test fun `a phone tool nobody gave a group is refused, a server's is not one of them`() {
        assertTrue(outcome("phone_new", PhonePolicyCategory.UiInteraction, ControlTier.Free).startsWith("[PERMISSION_DENIED]"))
        assertEquals("ran", outcome("phone__ring", PhonePolicyCategory.UiInteraction, ControlTier.Never))
    }

    @Test fun `an argument the tool does not read changes no group`() {
        val link = arrayOf<Pair<String, Any>>("link" to "https://example.com", "resolve_only" to true)
        assertEquals("asked", outcome("phone_open", PhonePolicyCategory.IntentLaunch, ControlTier.Confirm, *link))
        assertTrue(outcome("phone_open", PhonePolicyCategory.IntentLaunch, ControlTier.Never, *link).startsWith("[PERMISSION_DENIED]"))
        assertEquals("asked", outcome("phone_launch", PhonePolicyCategory.AppLaunch, ControlTier.Confirm, "label" to "Maps", "probe_duplicates" to true, "resolve_only" to true))
        assertEquals("only looks", "ran", outcome("phone_launch", PhonePolicyCategory.AppLaunch, ControlTier.Confirm, "label" to "Maps", "resolve_only" to true))
        assertEquals("null is nothing", "ran", outcome("phone_launch", PhonePolicyCategory.IntentLaunch, ControlTier.Confirm, "package_name" to "com.maps", "action" to JSONObject.NULL))
    }

    @Test fun `a tool that also only looks is asked about by the call, not by the tool`() = runBlocking {
        permission = AssistantPermission.AskFirst
        val apps = object : AssistantTool {
            override val name = "phone_apps"
            override val description = name
            override val parameters = emptyList<AssistantParameter>()
            override val kind = AssistantToolKind.Change
            override fun kindOf(arguments: JSONObject) = if (arguments.has("action")) kind else AssistantToolKind.Read
            override fun summary(arguments: JSONObject) = name
            override suspend fun run(arguments: JSONObject) = "ran"
        }
        val free = AgentPolicy(phoneTiers = PhonePolicyCategory.entries.associateWith { ControlTier.Free })
        val gate = AssistantGate(apps, runtime.workspace, chats, page, questions, runtime.root.path, "kinds", { permission }, { tap.copy(tool = "phone_apps") }, { free }) { _, _ -> }
        assertEquals("ran", scope.async { gate.run(JSONObject().put("query", "maps")) }.done())
        val changing = scope.async { runCatching { gate.run(JSONObject().put("action", "app_info")) } }
        until { stateHolder.current.assistant.approval != null }
        questions.answer("c1", AssistantAnswer.Deny)
        assertTrue(changing.done().isFailure)
    }

    private fun app(name: String) = AssistantElsewhere(name, AssistantPermissions.appRoot("com.$name"), AssistantElsewhere.Kind.App)

    /** A call that acts in [apps] and then says which of [others] it might go on in. */
    private fun several(session: String, apps: List<String>, others: List<String>, tier: ControlTier = ControlTier.Free): AssistantGate {
        val tool = object : AssistantTool, AssistantPlaceActor {
            override val name = "phone_actions"
            override val description = "Steps"
            override val parameters = emptyList<AssistantParameter>()
            override val kind = AssistantToolKind.Change
            override fun summary(arguments: JSONObject) = "Run 3 phone actions"
            override fun place(arguments: JSONObject) = places(arguments).firstOrNull()
            override fun places(arguments: JSONObject) = apps.map(::app)
            override suspend fun run(arguments: JSONObject): String {
                val allowed = currentCoroutineContext()[AssistantAllowed]!!
                return others.filter { allowed.allows(app(it)) }.joinToString().also { ran += it }
            }
        }
        val policy = AgentPolicy(phoneTiers = PhonePolicyCategory.entries.associateWith { ControlTier.Free } + (PhonePolicyCategory.UiInteraction to tier))
        return AssistantGate(tool, runtime.workspace, chats, page, questions, runtime.root.path, session, { permission }, { tap }, { policy }) { _, _ -> }
    }

    /** Answers the next question with [answer]: what it asked. */
    private fun answer(answer: AssistantAnswer): String {
        until { stateHolder.current.assistant.approval != null }
        val asked = AssistantPermissions.question(stateHolder.current.assistant.approval!!, "Home")
        questions.answer("c1", answer)
        until { stateHolder.current.assistant.approval?.let { AssistantPermissions.question(it, "Home") } != asked }
        return asked
    }

    @Test fun `each app a call opens is asked about, and it goes on in those alone`() = runBlocking {
        val both = scope.async { several("m1", listOf("chat", "maps"), listOf("chat", "maps", "bank")).run(JSONObject()) }
        assertEquals("Act in chat?", answer(AssistantAnswer.Allow))
        assertEquals("Act in maps?", answer(AssistantAnswer.AllowInChat))
        assertEquals("chat, maps", both.done())
        val later = scope.async { several("m1", listOf("chat", "maps"), listOf("chat", "maps", "bank")).run(JSONObject()) }
        assertEquals("allowed once is not allowed for later", "Act in chat?", answer(AssistantAnswer.Allow))
        assertEquals("chat, maps", later.done())
    }

    @Test fun `one app denied keeps the whole call from running`() = runBlocking {
        val call = scope.async { runCatching { several("m2", listOf("chat", "maps"), emptyList()).run(JSONObject()) } }
        answer(AssistantAnswer.Allow)
        answer(AssistantAnswer.Deny)
        assertEquals("The user did not allow acting in maps", call.done().exceptionOrNull()?.message)
        assertTrue(ran.isEmpty())
    }

    @Test fun `Android's own bars are not asked about after an app, and Full access may go on anywhere`() = runBlocking {
        val call = scope.async { several("m3", listOf("chat", "android.systemui"), listOf("android.systemui", "bank")).run(JSONObject()) }
        assertEquals("Act in chat?", answer(AssistantAnswer.Allow))
        assertEquals("android.systemui", call.done())
        permission = AssistantPermission.FullAccess
        assertEquals("chat, bank", several("m4", listOf("chat"), listOf("chat", "bank")).run(JSONObject()))
    }

    @Test fun `a group that always asks asks once for the call, and that covers its apps alone`() = runBlocking {
        val call = scope.async { several("m5", listOf("chat", "maps"), listOf("chat", "maps", "bank"), ControlTier.Confirm).run(JSONObject()) }
        answer(AssistantAnswer.Allow)
        assertEquals("chat, maps", call.done())
    }
}
