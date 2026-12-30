package dev.icode.mobile.bench

import dev.icode.mobile.data.agents.AgentExecutionPolicy
import dev.icode.mobile.data.agents.AgentMcpBridge
import dev.icode.mobile.data.agents.AgentPermissionBridge
import dev.icode.mobile.data.agents.AgentPermissionRequest
import dev.icode.mobile.data.agents.AgentSessionDriver
import dev.icode.mobile.data.agents.AgentTurnListener
import dev.icode.mobile.data.agents.AgentdClient
import dev.icode.mobile.data.agents.AgentdEndpoint
import dev.icode.mobile.data.agents.AgentdHttpException
import dev.icode.mobile.data.agents.AgentdManagement
import dev.icode.mobile.data.agents.TurnRequest
import dev.icode.mobile.data.agents.arr
import dev.icode.mobile.data.agents.bool
import dev.icode.mobile.data.agents.obj
import dev.icode.mobile.data.agents.str
import dev.icode.mobile.data.assistant.AssistantEvents
import dev.icode.mobile.data.assistant.AssistantStepLimitException
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.assistant.AssistantTurnException
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AgentRunningCommand
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.ContextUsageSnapshot
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * A coding agent (LarpCode, OpenCode) as a [ProofModel]: asked as a chat with it is, by its own program, which
 * reaches iCode's tools over the local link. For the length of a job that link leads to the job's tools; after it
 * the link is as it was. The chat is the job's own, in an empty [folder], and is deleted. Of all else the agent
 * can do, what it asks for is refused.
 */
internal class PhoneAgentModel(
    private val driver: AgentSessionDriver,
    private val client: AgentdClient,
    private val endpoint: suspend () -> AgentdEndpoint,
    private val home: File,
    private val folder: File,
    private val guestFolder: String,
    private val choice: Choice,
    private val linkMillis: Long = 5_000L,
    private val againMillis: Long = 500L,
) {
    /** What the user has chosen for the agent. */
    class Choice(val model: String?, val mode: String?, val effort: String?)

    private val api = driver.kind.apiPrefix
    private val name = driver.kind.displayName

    suspend fun ask(question: ProofQuestion, events: AssistantEvents) {
        val ep = endpoint()
        // The driver deletes these before any chat that has to ask first, as this one has.
        if (client.getJson(ep, "$api/x/permission/saved").arr("data").orEmpty().isNotEmpty()) throw AssistantTurnException("$name has approvals saved, which this would delete")
        val before = link(ep)
        val linked = CompletableDeferred<Unit>()
        val bridge = AgentMcpBridge(client, { linked.complete(Unit); question.tools })
        var chat: String? = null
        var over = false
        try {
            bridge.ensureRegistered(ep, driver.kind, home)
            if (link(ep).str("url") != bridge.mcpUrl) throw AssistantTurnException("$name did not take the phone tools")
            folder.mkdirs()
            val session = driver.ensureSession(ep, guestFolder, null).also { chat = it }
            // Some connect only once they are asked: then there is nothing to wait for.
            withTimeoutOrNull(linkMillis) { linked.await() }
            Turn(ep, session, bridge, question, events).run()
            over = true
        } finally {
            withContext(NonCancellable) {
                val gone = chat?.let { session ->
                    if (!over) runCatching { driver.abortTurn(ep, session) }
                    delete(ep, "$api/x/session/$session")
                }
                bridge.stop()
                folder.deleteRecursively()
                val path = "$api/mcp/${AgentMcpBridge.SERVER_NAME}"
                val put = if (before != null) client.putJson(ep, path, before) else client.deleteJson(ep, path)
                check(put.bool("success") != false) { "$name's link to iCode is not back as it was: turn it off and on in its settings" }
                check(gone != false) { "A chat of the test is left in $name" }
            }
        }
    }

    /** True once the chat at [path] is gone: one that has only just had its last word can still be there after a first go. */
    private suspend fun delete(ep: AgentdEndpoint, path: String): Boolean {
        repeat(DELETES) { before ->
            if (before > 0) delay(againMillis)
            runCatching { client.deleteJson(ep, path) }
            val look = runCatching { client.getJson(ep, path) }.exceptionOrNull()
            if ((look as? AgentdHttpException)?.statusCode == 404) return true
        }
        return false
    }

    private suspend fun link(ep: AgentdEndpoint) = client.getJson(ep, "$api/mcp").obj("servers").obj(AgentMcpBridge.SERVER_NAME)

    private inner class Turn(private val ep: AgentdEndpoint, private val session: String, private val bridge: AgentMcpBridge, private val question: ProofQuestion, private val events: AssistantEvents) {
        @Volatile private var stopped: Exception? = null
        @Volatile private var failure: String? = null
        private lateinit var work: Job

        suspend fun run() {
            val tools = question.tools.map(::Told)
            val prompt = AgentExecutionPolicy.composePrompt(question.text, emptyList(), isNewSession = true, AgentPolicy(), tools)
            val request = TurnRequest(
                session, guestFolder, prompt, choice.model, choice.mode, choice.effort,
                permission = AssistantPermission.AskFirst, toolLookup = tools.associateBy { it.name }::get,
            )
            question.asked()
            coroutineScope {
                work = launch(start = CoroutineStart.LAZY) { bridge.withActiveTurn(tools, question.step, onPhoneUsed = {}) { driver.runTurn(ep, request, Listener(this@coroutineScope)) } }
                work.join()
            }
            stopped?.let { throw it }
            failure?.let { throw AssistantTurnException(it) }
        }

        /** Neither the link nor the driver would hand [why] on to whoever asked: the first of them is kept, and the turn ends. */
        private fun stop(why: Exception) {
            if (stopped == null) stopped = why
            work.cancel()
        }

        /** Tells of its calls as the agent makes them; what ends the job goes to who asked, and not a word of it to the agent. */
        private inner class Told(private val tool: AssistantTool) : AssistantTool by tool {
            override suspend fun run(arguments: JSONObject): String {
                if (stopped != null) throw AssistantToolException(OVER)
                val call = checkNotNull(question.step.current)
                events.calling(call)
                return try {
                    tool.run(arguments).also { events.answered(AssistantResult(call.id, call.tool, it, failed = false)) }
                } catch (refused: AssistantToolException) {
                    events.answered(AssistantResult(call.id, call.tool, refused.message.orEmpty(), failed = true))
                    throw refused
                } catch (ended: CancellationException) {
                    stop(ended)
                    throw AssistantToolException(OVER)
                }
            }
        }

        private inner class Listener(private val scope: CoroutineScope) : AgentTurnListener {
            private var requests = 0
            private var text = ""

            override fun onReasoningDelta(full: String) = Unit
            override fun onTextDelta(full: String) { text = full }
            override fun onStep(summary: String) {
                question.step.progress(summary)
                // At a free model's limit LarpCode goes on from another address: not for a test. It can say so while its network starts, too.
                if (GOES_AROUND.containsMatchIn(summary)) stop(AssistantTurnException(NEW_ADDRESS))
            }
            override fun onToolCall(call: AssistantCall) { if (own(call.tool)) events.calling(call) }
            override fun onToolResult(result: AssistantResult) { if (own(result.tool)) events.answered(result) }
            override fun onApprovalNeeded(action: AgentPendingAction) = answer(action, "deny")
            override fun onPermissionRequest(request: AgentPermissionRequest) =
                answer(AgentPermissionBridge.toPendingAction(request), if (request.isIcodeMcpTool) "approve" else "deny")
            override fun onRunningCommands(commands: List<AgentRunningCommand>) = Unit
            override fun onComplete(finalText: String, reasoning: String) = Unit
            override fun onError(message: String) { failure = message }

            /** What one request has read and written comes at its end. */
            override fun onUsage(usage: ContextUsageSnapshot) {
                val tokens = usage.contextTokens ?: return
                if (stopped != null) return
                try {
                    // Without its calls: they have run by now, and an old tool reads the screen after the last of them alone.
                    events.replied(AssistantMessage.Reply(text, emptyList()))
                    text = ""
                    events.used(tokens)
                    if (++requests > question.maxRequests) throw AssistantStepLimitException()
                } catch (ended: CancellationException) {
                    stop(ended)
                } catch (limit: AssistantStepLimitException) {
                    stop(limit)
                }
            }

            private fun own(tool: String) = question.tools.none { tool.endsWith(it.name) }

            private fun answer(action: AgentPendingAction, decision: String) {
                scope.launch { AgentdManagement(client).answerAttention(ep, action, decision, if (decision == "deny") ONLY_PHONE else "") }
            }
        }
    }

    companion object {
        const val NEW_ADDRESS = "Its network changes the address: the free model's limit is reached, or it has only just started"
        private val GOES_AROUND = Regex("rotat|resetting session|resum", RegexOption.IGNORE_CASE)
        private const val DELETES = 6
        private const val OVER = "The job is over"
        private const val ONLY_PHONE = "Only the phone tools are for this job"
    }
}
