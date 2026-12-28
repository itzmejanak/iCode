package dev.icode.mobile.data.assistant.engine

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import kotlin.concurrent.thread

/**
 * Localhost HTTP server for Ktor/OkHttp wire tests (SSE, NDJSON, headers, and status codes).
 * Uses plain sockets because Android JVM unit tests do not ship `com.sun.net.httpserver`.
 */
internal class LocalHttpServer(private val answer: (Request) -> Response) : AutoCloseable {
    data class Request(
        val method: String,
        val path: String,
        val body: String,
        val headers: Map<String, String> = emptyMap(),
    )

    data class Response(
        val status: Int,
        val contentType: String,
        val body: String,
        val headers: Map<String, String> = emptyMap(),
    )

    private val socket = ServerSocket(0, BACKLOG, InetAddress.getByName("127.0.0.1"))
    val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())

    /** `http://127.0.0.1:<port>` followed by [path]. */
    fun address(path: String): String = "http://127.0.0.1:${socket.localPort}$path"

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val connection = runCatching { socket.accept() }.getOrNull() ?: break
                runCatching { connection.use(::serve) }
            }
        }
    }

    private fun serve(connection: Socket) {
        val input = connection.getInputStream()
        val start = line(input)?.split(' ') ?: return
        val headers = generateSequence { line(input)?.takeIf(String::isNotEmpty) }
            .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        val body = when {
            headers["transfer-encoding"].equals("chunked", ignoreCase = true) -> chunked(input)
            else -> input.readNBytes(headers["content-length"]?.toIntOrNull() ?: 0)
        }
        val request = Request(start[0], start.getOrElse(1) { "/" }, body.decodeToString(), headers)
        requests += request
        val response = answer(request)
        val bytes = response.body.toByteArray()
        val head = "HTTP/1.1 ${response.status} Answered\r\nContent-Type: ${response.contentType}\r\n" +
            response.headers.entries.joinToString("") { (name, value) -> "$name: $value\r\n" }
        runCatching {
            connection.getOutputStream().run {
                when (response.contentType) {
                    EVENT_STREAM -> writeChunked(head, response.body.split(EVENT_END))
                    NDJSON -> writeChunked(head, response.body.lines().filter(String::isNotEmpty).map { "$it\n" })
                    else -> {
                        write("${head}Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(bytes)
                    }
                }
                flush()
            }
        }
    }

    private fun java.io.OutputStream.writeChunked(head: String, parts: List<String>) {
        write("${head}Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n".toByteArray())
        parts.filter(String::isNotEmpty).forEach { part ->
            val chunk = part.toByteArray()
            write("${chunk.size.toString(HEX)}\r\n".toByteArray() + chunk + "\r\n".toByteArray())
            flush()
            Thread.sleep(EVENT_GAP_MILLIS)
        }
        write("0\r\n\r\n".toByteArray())
    }

    private fun line(input: InputStream): String? {
        val bytes = ByteArrayOutputStream()
        while (true) {
            val byte = input.read()
            if (byte == -1) return if (bytes.size() == 0) null else bytes.toString(Charsets.ISO_8859_1.name())
            if (byte == '\n'.code) return bytes.toString(Charsets.ISO_8859_1.name()).removeSuffix("\r")
            bytes.write(byte)
        }
    }

    private fun chunked(input: InputStream): ByteArray {
        val body = ByteArrayOutputStream()
        while (true) {
            val size = line(input)?.substringBefore(';')?.trim()?.toIntOrNull(HEX) ?: break
            if (size == 0) break
            body.write(input.readNBytes(size))
            line(input)
        }
        return body.toByteArray()
    }

    override fun close() = socket.close()

    private companion object {
        const val BACKLOG = 8
        const val HEX = 16
        const val EVENT_STREAM = "text/event-stream"
        const val NDJSON = "application/x-ndjson"
        const val EVENT_GAP_MILLIS = 15L
        val EVENT_END = Regex("(?<=\n\n)")
    }
}
