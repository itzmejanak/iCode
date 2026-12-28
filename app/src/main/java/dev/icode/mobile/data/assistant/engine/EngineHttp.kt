package dev.icode.mobile.data.assistant.engine

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readUTF8Line
import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Direct Ktor 3.6.3 HTTP/SSE/NDJSON transport shared by every built-in provider adapter.
 * No third-party agent HTTP wrapper, no implicit ServiceLoader, and exact status/body reporting.
 */
internal class EngineHttp(val client: HttpClient = createClient()) : Closeable {
    suspend fun getText(provider: String, url: String, headers: Map<String, String>): String =
        execute(provider) {
            val response = client.get(url) { headers.forEach { (k, v) -> header(k, v) } }
            requireOk(provider, response)
        }

    suspend fun postText(provider: String, url: String, headers: Map<String, String>, body: String): String =
        execute(provider) {
            val response = client.post(url) {
                contentType(ContentType.Application.Json)
                headers.forEach { (k, v) -> header(k, v) }
                setBody(body)
            }
            requireOk(provider, response)
        }

    /**
     * Streams a Server-Sent Events POST response without automatic reconnection, dispatching every
     * complete event `(eventType, data)`. Non-2xx and non-SSE content types throw [EngineHttpException].
     */
    suspend fun streamSse(
        provider: String,
        url: String,
        headers: Map<String, String>,
        body: String,
        onEvent: suspend (event: String?, data: String) -> Unit,
    ) = execute(provider) {
        client.preparePost(url) {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Accept, ContentType.Text.EventStream.toString())
            header(HttpHeaders.CacheControl, "no-cache")
            headers.forEach { (k, v) -> header(k, v) }
            setBody(body)
        }.execute { response ->
            if (!response.status.isSuccess()) {
                throw EngineHttpException(provider, response.status.value, readError(response))
            }
            val type = response.contentType()?.withoutParameters()
            if (type != null && type != ContentType.Text.EventStream) {
                throw EngineHttpException(provider, response.status.value, readError(response))
            }
            val channel = response.bodyAsChannel()
            var eventName: String? = null
            val dataLines = mutableListOf<String>()
            suspend fun flush() {
                if (dataLines.isNotEmpty() || eventName != null) {
                    val data = dataLines.joinToString("\n")
                    val name = eventName
                    dataLines.clear()
                    eventName = null
                    onEvent(name, data)
                }
            }
            while (true) {
                currentCoroutineContext().ensureActive()
                val line = channel.readUTF8Line(MAX_SSE_LINE_CHARS) ?: break
                when {
                    line.isEmpty() -> flush()
                    line.startsWith(":") -> Unit
                    line.startsWith("event:") -> eventName = line.removePrefix("event:").trim().ifEmpty { null }
                    line.startsWith("data:") -> dataLines += line.removePrefix("data:").removePrefix(" ")
                }
            }
            flush()
        }
    }

    /** Streams a newline-delimited JSON POST response (Ollama's `/api/chat`). */
    suspend fun streamNdjson(
        provider: String,
        url: String,
        headers: Map<String, String>,
        body: String,
        onLine: suspend (String) -> Unit,
    ) = execute(provider) {
        client.preparePost(url) {
            contentType(ContentType.Application.Json)
            headers.forEach { (k, v) -> header(k, v) }
            setBody(body)
        }.execute { response ->
            if (!response.status.isSuccess()) {
                throw EngineHttpException(provider, response.status.value, readError(response))
            }
            val channel = response.bodyAsChannel()
            while (true) {
                currentCoroutineContext().ensureActive()
                val line = channel.readUTF8Line(MAX_SSE_LINE_CHARS) ?: break
                if (line.isNotBlank()) onLine(line)
            }
        }
    }

    override fun close() = client.close()

    private suspend fun requireOk(provider: String, response: HttpResponse): String {
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) throw EngineHttpException(provider, response.status.value, text)
        return text
    }

    private suspend fun readError(response: HttpResponse): String? = try {
        response.bodyAsText()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun <T> execute(provider: String, block: suspend () -> T): T = try {
        block()
    } catch (stopped: CancellationException) {
        throw stopped
    } catch (http: EngineHttpException) {
        throw http
    } catch (turn: dev.icode.mobile.data.assistant.AssistantTurnException) {
        throw turn
    } catch (bad: SerializationException) {
        throw bad
    } catch (other: Exception) {
        throw EngineHttpException(provider, message = other.message, cause = other)
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 30_000L
        private const val REQUEST_TIMEOUT_MS = 900_000L
        private const val SOCKET_TIMEOUT_MS = 900_000L
        private const val LIVE_INTERVAL_MS = 100L
        private const val MAX_SSE_LINE_CHARS = 16 * 1024 * 1024

        val json: Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
        }

        fun createClient(): HttpClient = HttpClient(OkHttp) {
            followRedirects = true
            install(HttpTimeout) {
                connectTimeoutMillis = CONNECT_TIMEOUT_MS
                requestTimeoutMillis = REQUEST_TIMEOUT_MS
                socketTimeoutMillis = SOCKET_TIMEOUT_MS
            }
        }

        /** Runs [block] while coalescing live `(reasoning, text)` updates to at most ~10 Hz. */
        suspend fun <T> withLiveThrottle(
            onLive: ((reasoning: String, text: String) -> Unit)?,
            block: suspend (notify: (reasoning: String, text: String) -> Unit) -> T,
        ): T {
            if (onLive == null) return block { _, _ -> }
            return coroutineScope {
                val lock = Any()
                var latestReasoning = ""
                var latestText = ""
                val version = MutableStateFlow(0)
                val emitter = launch {
                    version.collect { tick ->
                        if (tick == 0) return@collect
                        val (r, t) = synchronized(lock) { latestReasoning to latestText }
                        onLive(r, t)
                        delay(LIVE_INTERVAL_MS)
                    }
                }
                try {
                    block { reasoning, text ->
                        synchronized(lock) {
                            latestReasoning = reasoning
                            latestText = text
                        }
                        version.value += 1
                    }
                } finally {
                    emitter.cancel()
                }
            }
        }
    }
}
