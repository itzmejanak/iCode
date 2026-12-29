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
import org.json.JSONObject

/**
 * Serves the test [page], `assets/phone-proof.html`, on this phone alone and passes what it says to [reports].
 */
internal class PhoneProofServer(private val page: ByteArray, private val reports: ProofReports) : AutoCloseable {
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
        reports.open(run)
        return "http://$HOST:$port/${case.id}/$run"
    }

    override fun close() = server.stop(0, 0)

    private fun ApplicationCall.run(): Int? = parameters["run"]?.toIntOrNull()?.takeIf(reports::knows)

    private fun keep(run: Int, said: JSONObject) {
        val items = said.optJSONObject("items")?.let { items ->
            items.keys().asSequence().associateWith { name -> items.getJSONArray(name).let { ProofItem(it.getString(0), it.getString(1)) } }
        }
        reports.say(run, said.getLong("at"), items, if (said.isNull("error")) null else said.getString("error"))
    }

    private companion object {
        const val HOST = "127.0.0.1"
        const val PATH = "/{case}/{run}"
    }
}
