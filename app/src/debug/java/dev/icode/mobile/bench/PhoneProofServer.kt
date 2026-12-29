package dev.icode.mobile.bench

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** The cases of the test page, `assets/phone-proof.html`: each its own `<section>`. */
internal enum class ProofCase { Lines, Growing, Mixed, Editor, Choices, Late }

/** What the page of one run has reported; [heardAt] is the page's clock at its last word, a change or a beat. */
internal data class ProofReport(val states: List<ProofState> = emptyList(), val heardAt: Long = 0L, val error: String? = null)

/**
 * Serves the test [page] on this phone alone and keeps what it reports, run by run. Only a run handed out
 * by [open] is listened to, so a tab left from an earlier run cannot speak for the next.
 */
internal class PhoneProofServer(private val page: ByteArray) : AutoCloseable {
    private val reports = MutableStateFlow<Map<Int, ProofReport>>(emptyMap())
    private var port = 0
    private val server: EmbeddedServer<*, *> = embeddedServer(CIO, host = HOST, port = 0) {
        routing {
            get(PATH) {
                if (call.run() == null) call.respond(HttpStatusCode.NotFound) else call.respondBytes(page, ContentType.Text.Html)
            }
            post(PATH) {
                val run = call.run() ?: return@post call.respond(HttpStatusCode.NotFound)
                val said = call.receiveText()
                val kept = runCatching { keep(run, JSONObject(said)) }.isSuccess
                call.respond(if (kept) HttpStatusCode.NoContent else HttpStatusCode.BadRequest)
            }
        }
    }

    suspend fun start(): PhoneProofServer = apply {
        server.start(wait = false)
        port = server.engine.resolvedConnectors().single().port
    }

    /** The address of [case] for a new [run]. */
    fun open(case: ProofCase, run: Int): String {
        reports.update { it + (run to ProofReport()) }
        return "http://$HOST:$port/${case.name.lowercase()}/$run"
    }

    fun report(run: Int): ProofReport = reports.value[run] ?: ProofReport()

    /** The report of [run] once the page has spoken after [at], and so shows what became of everything before; null when it does not. */
    suspend fun reportAfter(run: Int, at: Long, limitMillis: Long): ProofReport? =
        withTimeoutOrNull(limitMillis) { reports.first { all -> all[run]?.let { it.heardAt > at } == true }[run] }

    override fun close() = server.stop(0, 0)

    private fun ApplicationCall.run(): Int? = parameters["run"]?.toIntOrNull()?.takeIf { it in reports.value }

    private fun keep(run: Int, said: JSONObject) {
        val at = said.getLong("at")
        val state = said.optJSONObject("items")?.let { items ->
            ProofState(at, items.keys().asSequence().associateWith { name -> items.getJSONArray(name).let { ProofItem(it.getString(0), it.getString(1)) } })
        }
        val error = if (said.isNull("error")) null else said.getString("error")
        reports.update { all ->
            val before = all.getValue(run)
            all + (run to ProofReport(if (state == null) before.states else before.states + state, at, before.error ?: error))
        }
    }

    private companion object {
        const val HOST = "127.0.0.1"
        const val PATH = "/{case}/{run}"
    }
}
