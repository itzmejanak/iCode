package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantPicture
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.assistant.mcp.McpSchema
import dev.icode.mobile.domain.CodingAgentKind
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respond
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.server.mcpStreamableHttp
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ContentBlock
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONObject

/** Loopback Streamable HTTP MCP server exposing iCode superpower tools to external coding agents. */
internal class AgentMcpBridge(
    private val client: AgentdClient,
    private val catalogTools: () -> List<AssistantTool>,
    private val version: String = "1.0.0",
) {
    private data class Binding(val tools: List<AssistantTool>, val step: AssistantStep, val onPhoneUsed: () -> Unit)

    private val lock = Mutex()
    private val registeredFor = ConcurrentHashMap<CodingAgentKind, String>()
    private val liveServers = Collections.newSetFromMap(ConcurrentHashMap<Server, Boolean>())
    @Volatile private var server: EmbeddedServer<*, *>? = null
    @Volatile private var port: Int = 0
    @Volatile private var bearerToken: String = ""
    @Volatile private var activeBinding: Binding? = null

    val isRunning: Boolean get() = server != null && port > 0
    val mcpUrl: String get() = "http://$HOST:$port/mcp"
    internal val authToken: String get() = bearerToken

    /** Starts the loopback server once and returns `(url, token)`. */
    suspend fun ensureStarted(): Pair<String, String> = lock.withLock {
        if (server == null) {
            val token = generateToken()
            val instance = withContext(Dispatchers.IO) {
                val created = buildServer(token)
                created.start(wait = false)
                val boundPort = created.engine.resolvedConnectors().single().port
                bearerToken = token
                port = boundPort
                created
            }
            server = instance
        }
        mcpUrl to bearerToken
    }

    /** Stops the loopback server and clears registration stamps. */
    fun stop() {
        val current = server
        server = null
        port = 0
        bearerToken = ""
        activeBinding = null
        liveServers.clear()
        registeredFor.clear()
        current?.stop(STOP_GRACE_MS, STOP_TIMEOUT_MS)
    }

    /** Pushes the latest offered superpower tools onto any already-open MCP sessions. */
    fun syncTools(tools: List<AssistantTool>) = syncLiveServers(filterSuperpowerTools(tools))

    /** Binds [turnTools] and the turn's live [step] for the duration of one external coding-agent turn. */
    suspend fun <T> withActiveTurn(
        turnTools: List<AssistantTool>,
        step: AssistantStep = AssistantStep(),
        onPhoneUsed: () -> Unit,
        block: suspend () -> T,
    ): T {
        val filtered = filterSuperpowerTools(turnTools)
        activeBinding = Binding(filtered, step, onPhoneUsed)
        syncLiveServers(filtered)
        return try {
            block()
        } finally {
            activeBinding = null
        }
    }

    /** Idempotently registers `"icode"` MCP server inside [kind]'s native configuration. */
    suspend fun ensureRegistered(
        endpoint: AgentdEndpoint,
        kind: CodingAgentKind,
        guestHomeRoot: File,
        force: Boolean = false,
    ): Boolean {
        val (url, token) = ensureStarted()
        val stamp = "$url|$token"
        if (!force && registeredFor[kind] == stamp) return true
        val ok = runCatching {
            AgentMcpRegistry.register(client, endpoint, kind, guestHomeRoot, url, token)
        }.isSuccess
        if (ok) registeredFor[kind] = stamp
        return ok
    }

    /** Cleanly unregisters `"icode"` MCP server from [kind]'s native configuration. */
    suspend fun unregister(endpoint: AgentdEndpoint, kind: CodingAgentKind, guestHomeRoot: File) {
        registeredFor.remove(kind)
        runCatching { AgentMcpRegistry.unregister(client, endpoint, kind, guestHomeRoot) }
    }

    private fun buildServer(expectedToken: String): EmbeddedServer<*, *> = embeddedServer(CIO, host = HOST, port = 0) {
        intercept(ApplicationCallPipeline.Plugins) {
            val header = call.request.headers[HttpHeaders.Authorization]
            val candidate = header?.takeIf { it.startsWith("Bearer ") }?.removePrefix("Bearer ")?.trim().orEmpty()
            if (!constantTimeEquals(expectedToken, candidate)) {
                call.respond(HttpStatusCode.Unauthorized)
                finish()
            }
        }
        mcpStreamableHttp { createMcpServer() }
    }

    private fun createMcpServer(): Server = Server(
        Implementation(SERVER_NAME, version, "iCode"),
        ServerOptions(ServerCapabilities(tools = ServerCapabilities.Tools(listChanged = true))),
    ).apply {
        liveServers.add(this)
        onClose { liveServers.remove(this) }
        val tools = activeBinding?.tools ?: filterSuperpowerTools(catalogTools())
        tools.forEach { registerTool(this, it) }
    }

    private fun registerTool(target: Server, tool: AssistantTool) {
        target.addTool(tool.name, tool.description, McpSchema.schemaOf(tool.parameters)) { request ->
            executeTool(tool.name, request.arguments)
        }
    }

    private fun syncLiveServers(tools: List<AssistantTool>) {
        val desired = tools.associateBy { it.name }
        liveServers.toList().forEach { srv ->
            runCatching {
                // One that takes something else now, as in another mode, is given out anew.
                srv.tools.values.map { it.tool }.filterNot { held -> desired[held.name]?.let { it.description == held.description && McpSchema.schemaOf(it.parameters) == held.inputSchema } == true }
                    .forEach { srv.removeTool(it.name) }
                (desired.keys - srv.tools.keys).forEach { registerTool(srv, desired.getValue(it)) }
            }
        }
    }

    private suspend fun executeTool(name: String, arguments: JsonObject?): CallToolResult {
        val binding = activeBinding ?: return errorResult(IDLE_ERROR)
        val tool = binding.tools.firstOrNull { it.name == name } ?: return errorResult("$name is not offered right now")
        if (name.startsWith("phone_")) binding.onPhoneUsed()
        val call = AgentEventParser.buildToolCall(UUID.randomUUID().toString(), name, arguments, "", toolLookup = { n -> binding.tools.firstOrNull { it.name == n } })
        binding.step.current = call
        if (name.startsWith("phone_")) binding.step.progress(call.summary)
        return try {
            CallToolResult(content(tool.run(JSONObject(arguments?.toString() ?: "{}")), binding.step.take()))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (refused: AssistantToolException) {
            CallToolResult(content(refused.message ?: "Refused", binding.step.take()), isError = true)
        } catch (failed: Throwable) {
            errorResult(failed.message ?: failed.javaClass.simpleName)
        } finally {
            binding.step.current = null
        }
    }

    /** [text] with the [picture] its call left: a refusal carries one as an answer does. */
    private fun content(text: String, picture: AssistantPicture?): List<ContentBlock> = buildList {
        add(TextContent(text))
        if (picture != null) add(ImageContent(Base64.getEncoder().encodeToString(picture.bytes), picture.mimeType))
    }

    private fun errorResult(message: String) = CallToolResult(listOf(TextContent(message)), isError = true)

    companion object {
        const val SERVER_NAME = AgentMcpRegistry.SERVER_NAME
        private const val HOST = "127.0.0.1"
        private const val TOKEN_BYTES = 32
        private const val STOP_GRACE_MS = 200L
        private const val STOP_TIMEOUT_MS = 800L
        private const val IDLE_ERROR = "iCode's tools run only while answering a message inside iCode."

        private val DUPLICATE_TOOLS = setOf(
            "list_files", "read_file", "search_text", "git_status", "git_diff",
            "write_file", "edit_file", "run_command",
        )
        private val random = SecureRandom()

        internal fun filterSuperpowerTools(tools: List<AssistantTool>): List<AssistantTool> =
            tools.filterNot { it.name in DUPLICATE_TOOLS }

        internal fun generateToken(): String =
            ByteArray(TOKEN_BYTES).also(random::nextBytes).joinToString("") { "%02x".format(it) }

        internal fun constantTimeEquals(expected: String, candidate: String): Boolean {
            val a = expected.toByteArray(Charsets.UTF_8)
            val b = candidate.toByteArray(Charsets.UTF_8)
            if (a.isEmpty() || a.size != b.size) return false
            var diff = 0
            for (i in a.indices) diff = diff or (a[i].toInt() xor b[i].toInt())
            return diff == 0
        }

        internal fun upsertCodexToml(existing: String, url: String, token: String): String =
            AgentMcpRegistry.upsertCodexToml(existing, url, token)

        internal fun registerCodexToml(guestHomeRoot: File, url: String, token: String) =
            AgentMcpRegistry.registerCodexToml(guestHomeRoot, url, token)
    }
}
