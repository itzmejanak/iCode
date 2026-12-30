package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.CodingAgentKind
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What every coding agent must do before a message (#95, docs/chat-memory.md): go on in the session it has, make
 * another when that one is gone, and take nothing else for gone. An agent added to iCode is added to [answers].
 * OpenCode's and Codex's answers are those of OpenCode 1.19.0 and Codex 0.180.0; the others are the service's own.
 */
class AgentSessionGoneTest {
    private enum class Session { There, Gone, Unsure }

    private class Answer(val body: String, val status: HttpStatusCode = HttpStatusCode.OK)

    /** What the background service answers to [path] with [body] about a session, as each agent's side of it does. */
    private fun answers(kind: CodingAgentKind, session: Session, method: String, path: String, body: String): Answer = when (kind) {
        CodingAgentKind.OpenCode, CodingAgentKind.LarpCode -> when {
            method == "GET" && "/session/" in path -> when (session) {
                Session.There -> Answer("""{"data":{"id":"$OLD_OPENCODE"}}""")
                Session.Gone -> Answer("""{"_tag":"SessionNotFoundError","sessionID":"$OLD_OPENCODE","message":"Session not found: $OLD_OPENCODE"}""", HttpStatusCode.NotFound)
                Session.Unsure -> Answer("404 page not found", HttpStatusCode.NotFound)
            }
            else -> Answer("{}")
        }
        CodingAgentKind.Codex -> when {
            "thread/start" in body -> Answer("""{"success":true,"result":{"thread":{"id":"new-thread"}}}""")
            session == Session.There -> Answer("""{"success":true,"result":{"thread":{"id":"$OLD"}}}""")
            session == Session.Gone -> Answer("""{"success":false,"error":"thread not loaded: $OLD","code":-32600}""")
            else -> Answer("""{"success":false,"error":"codex was not found on this device","codex_unavailable":true}""")
        }
        CodingAgentKind.Claude -> when (session) {
            Session.There -> Answer("""{"success":true,"subagents":[],"updated_at":1,"size_bytes":2}""")
            Session.Gone -> Answer("""{"success":true,"subagents":[]}""")
            Session.Unsure -> Answer("""{"success":false,"error":"busy"}""", HttpStatusCode.InternalServerError)
        }
        CodingAgentKind.DeepSeekHarness -> when {
            "session/resume" !in body -> Answer("""{"success":true,"result":{}}""")
            session == Session.There -> Answer("""{"success":true,"result":{}}""")
            session == Session.Gone -> Answer("""{"success":false,"error":"this chat does not exist in dsh"}""")
            else -> Answer("""{"success":false,"error":"dsh exited","dsh_unavailable":true}""")
        }
        CodingAgentKind.Antigravity -> when {
            "session/new" in body -> Answer("""{"success":true,"result":{"sessionId":"new-agy"}}""")
            session == Session.Gone -> Answer("""{"success":false,"error":"Resource not found","code":-32002}""")
            else -> Answer("""{"success":true,"result":{}}""")
        }
    }

    private fun driver(kind: CodingAgentKind, client: AgentdClient): AgentSessionDriver = when (kind) {
        CodingAgentKind.OpenCode, CodingAgentKind.LarpCode -> OpenCodeDriver(client, kind)
        CodingAgentKind.Codex -> CodexDriver(client)
        CodingAgentKind.Claude -> ClaudeDriver(client)
        CodingAgentKind.DeepSeekHarness -> DshDriver(client)
        CodingAgentKind.Antigravity -> AntigravityDriver(client)
    }

    private fun opened(kind: CodingAgentKind, session: Session): String = runBlocking {
        withTimeout(15_000) {
            val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
                routing {
                    route("{...}") {
                        handle {
                            val answer = answers(kind, session, call.request.httpMethod.value, call.request.path(), call.receiveText())
                            call.respondText(answer.body, ContentType.Application.Json, answer.status)
                        }
                    }
                }
            }.start(wait = false)
            try {
                AgentdClient().use { driver(kind, it).ensureSession(AgentdEndpoint(server.engine.resolvedConnectors().first().port, "tok"), "/w", old(kind)) }
            } finally {
                server.stop(50, 200)
            }
        }
    }

    private fun old(kind: CodingAgentKind) = if (kind == CodingAgentKind.OpenCode || kind == CodingAgentKind.LarpCode) OLD_OPENCODE else OLD

    @Test fun `every agent goes on in the session it has`() = CodingAgentKind.entries.forEach { kind ->
        assertEquals(kind.name, old(kind), opened(kind, Session.There))
    }

    @Test fun `every agent makes another session when its own is gone`() = CodingAgentKind.entries.forEach { kind ->
        val made = opened(kind, Session.Gone)
        assertNotEquals(kind.name, old(kind), made)
        assertTrue(kind.name, made.isNotBlank())
    }

    @Test fun `an answer that says something else is not taken for gone`() = CodingAgentKind.entries.forEach { kind ->
        val made = runCatching { opened(kind, Session.Unsure) }
        assertTrue("${kind.name}: ${made.getOrNull()}", made.isFailure || made.getOrNull() == old(kind))
    }

    private companion object {
        const val OLD = "0b0e7a52-6f0e-4c0f-9a55-3d1f7a3a1c11"
        const val OLD_OPENCODE = "ses_0123456789abcdef"
    }
}
