package dev.icode.mobile.data.agents

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.plugins.sse.sse
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import java.io.Closeable
import java.io.IOException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

/** Raised when `icode-agentd` returns a non-2xx HTTP response. */
internal class AgentdHttpException(val statusCode: Int, val body: String) :
    IOException("agentd HTTP $statusCode: ${body.take(240)}")

/**
 * Authenticated loopback HTTP, SSE, and WebSocket client for `icode-agentd`.
 *
 * Uses Ktor's OkHttp engine already bundled with iCode. Short JSON calls carry a 30 s timeout;
 * SSE and WebSocket streams stay open without an artificial read timeout until cancelled.
 */
internal class AgentdClient(
    private val http: HttpClient = defaultHttpClient(),
    private val ownsClient: Boolean = true,
) : Closeable {
    /** Returns true when `GET /health` responds with HTTP 200 and `{"ok":true}`. */
    suspend fun health(endpoint: AgentdEndpoint): Boolean = runCatching {
        val response = http.get("${endpoint.baseUrl}/health")
        response.status.isSuccess() && AgentdJson.parseObject(response.bodyAsText()).bool("ok") == true
    }.getOrDefault(false)

    suspend fun getJson(endpoint: AgentdEndpoint, path: String): JsonObject {
        val response = http.get("${endpoint.baseUrl}${normalizePath(path)}") {
            header(HttpHeaders.Authorization, bearer(endpoint.token))
        }
        return parseChecked(response)
    }

    suspend fun postJson(
        endpoint: AgentdEndpoint,
        path: String,
        body: JsonElement = buildJsonObject {},
    ): JsonObject {
        val response = http.post("${endpoint.baseUrl}${normalizePath(path)}") {
            header(HttpHeaders.Authorization, bearer(endpoint.token))
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }
        return parseChecked(response)
    }

    suspend fun deleteJson(endpoint: AgentdEndpoint, path: String): JsonObject {
        val response = http.delete("${endpoint.baseUrl}${normalizePath(path)}") {
            header(HttpHeaders.Authorization, bearer(endpoint.token))
        }
        return parseChecked(response)
    }

    /** Streams Server-Sent Events from [path] with Bearer authentication until cancelled. */
    suspend fun collectSse(
        endpoint: AgentdEndpoint,
        path: String,
        onEvent: suspend (event: String?, data: String) -> Unit,
    ) {
        http.sse(
            urlString = "${endpoint.baseUrl}${normalizePath(path)}",
            request = {
                header(HttpHeaders.Authorization, bearer(endpoint.token))
                header(HttpHeaders.Accept, "text/event-stream")
            },
        ) {
            incoming.collect { event ->
                val data = event.data ?: return@collect
                onEvent(event.event, data)
            }
        }
    }

    /**
     * Connects to a WebSocket endpoint on `icode-agentd`, passing the bearer token via query
     * string (`?token=...`) as accepted by `agentd/main.go`. Sends each text frame from [outgoing]
     * if provided and delivers every incoming text frame to [onText].
     */
    suspend fun collectWebSocket(
        endpoint: AgentdEndpoint,
        path: String,
        onText: suspend (String) -> Unit,
        outgoing: Flow<String>? = null,
    ) {
        val authedPath = AgentdJson.appendTokenQuery(normalizePath(path), endpoint.token)
        http.webSocket(urlString = "ws://127.0.0.1:${endpoint.port}$authedPath") {
            coroutineScope {
                val sender = outgoing?.let { flow ->
                    launch {
                        flow.collect { text -> send(Frame.Text(text)) }
                    }
                }
                try {
                    for (frame in incoming) {
                        if (frame is Frame.Text) onText(frame.readText())
                    }
                } finally {
                    sender?.cancel()
                }
            }
        }
    }

    override fun close() {
        if (ownsClient) http.close()
    }

    private suspend fun parseChecked(response: HttpResponse): JsonObject {
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) {
            throw AgentdHttpException(response.status.value, text)
        }
        return AgentdJson.parseObject(text)
    }

    private fun normalizePath(path: String): String = if (path.startsWith('/')) path else "/$path"

    private fun bearer(token: String): String = "Bearer $token"

    companion object {
        private const val REQUEST_TIMEOUT_MS = 30_000L

        fun defaultHttpClient(): HttpClient = HttpClient(OkHttp) {
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000L
                requestTimeoutMillis = REQUEST_TIMEOUT_MS
            }
            install(SSE)
            install(WebSockets)
        }
    }
}
