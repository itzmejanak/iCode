package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.CodingAgentKind
import java.io.File
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Registers and unregisters iCode's `"icode"` MCP server inside each coding agent's native
 * configuration without clobbering user-defined MCP entries.
 */
internal object AgentMcpRegistry {
    const val SERVER_NAME = "icode"
    private const val TOML_START = "# icode-mcp-start"
    private const val TOML_END = "# icode-mcp-end"

    suspend fun register(
        client: AgentdClient,
        endpoint: AgentdEndpoint,
        kind: CodingAgentKind,
        guestHomeRoot: File,
        url: String,
        token: String,
    ) {
        when {
            kind.capabilities.isOpenCodeProtocol -> client.putJson(
                endpoint,
                "${kind.apiPrefix}/mcp/$SERVER_NAME",
                buildJsonObject {
                    put("type", "remote")
                    put("url", url)
                    put("headers", buildJsonObject { put("Authorization", "Bearer $token") })
                },
            )
            kind == CodingAgentKind.DeepSeekHarness -> {
                val existing = runCatching { client.getJson(endpoint, "/api/dsh/config").obj("config")?.arr("mcp") }.getOrNull()
                val merged = buildJsonArray {
                    existing?.forEach { if (it.asObj()?.str("name") != SERVER_NAME) add(it) }
                    add(
                        buildJsonObject {
                            put("name", SERVER_NAME)
                            put("transport", "streamable-http")
                            put("url", url)
                            put("headers", buildJsonObject { put("Authorization", "Bearer $token") })
                        },
                    )
                }
                client.postJson(endpoint, "/api/dsh/config", buildJsonObject { put("mcp", merged) })
            }
            kind == CodingAgentKind.Codex -> {
                registerCodexToml(guestHomeRoot, url, token)
                reloadCodexMcpIfRunning(client, endpoint)
            }
            else -> {
                // Standard REST HTTP MCP contract shared by Claude Code and future REST agents.
                runCatching { client.deleteJson(endpoint, "${kind.apiPrefix}/mcp?name=$SERVER_NAME&scope=user") }
                client.postJson(
                    endpoint,
                    "${kind.apiPrefix}/mcp",
                    buildJsonObject {
                        put("name", SERVER_NAME)
                        put("scope", "user")
                        put("transport", "http")
                        put("url", url)
                        put("headers", buildJsonObject { put("Authorization", "Bearer $token") })
                    },
                )
            }
        }
    }

    suspend fun unregister(
        client: AgentdClient,
        endpoint: AgentdEndpoint,
        kind: CodingAgentKind,
        guestHomeRoot: File,
    ) {
        when {
            kind.capabilities.isOpenCodeProtocol -> runCatching { client.deleteJson(endpoint, "${kind.apiPrefix}/mcp/$SERVER_NAME") }
            kind == CodingAgentKind.DeepSeekHarness -> {
                val existing = runCatching { client.getJson(endpoint, "/api/dsh/config").obj("config")?.arr("mcp") }.getOrNull() ?: return
                val filtered = buildJsonArray {
                    existing.forEach { if (it.asObj()?.str("name") != SERVER_NAME) add(it) }
                }
                if (filtered.size != existing.size) {
                    client.postJson(endpoint, "/api/dsh/config", buildJsonObject { put("mcp", filtered) })
                }
            }
            kind == CodingAgentKind.Codex -> {
                unregisterCodexToml(guestHomeRoot)
                reloadCodexMcpIfRunning(client, endpoint)
            }
            else -> runCatching { client.deleteJson(endpoint, "${kind.apiPrefix}/mcp?name=$SERVER_NAME&scope=user") }
        }
    }

    private suspend fun reloadCodexMcpIfRunning(client: AgentdClient, endpoint: AgentdEndpoint) {
        val running = runCatching { client.getJson(endpoint, "/api/codex/status").bool("running") == true }.getOrDefault(false)
        if (!running) return
        runCatching {
            client.postJson(
                endpoint,
                "/api/codex/rpc",
                buildJsonObject {
                    put("method", "config/mcpServer/reload")
                    put("params", buildJsonObject {})
                },
            )
        }
    }

    internal fun upsertCodexToml(existing: String, url: String, token: String): String {
        val block = "$TOML_START\n[mcp_servers.$SERVER_NAME]\nurl = \"$url\"\nhttp_headers = { Authorization = \"Bearer $token\" }\n$TOML_END"
        val startIdx = existing.indexOf(TOML_START)
        val endIdx = existing.indexOf(TOML_END)
        if (startIdx >= 0 && endIdx > startIdx) {
            return existing.substring(0, startIdx) + block + existing.substring(endIdx + TOML_END.length)
        }
        val trimmed = existing.trimEnd()
        return if (trimmed.isEmpty()) "$block\n" else "$trimmed\n\n$block\n"
    }

    internal fun removeCodexToml(existing: String): String {
        val startIdx = existing.indexOf(TOML_START)
        val endIdx = existing.indexOf(TOML_END)
        if (startIdx < 0 || endIdx < startIdx) return existing
        val before = existing.substring(0, startIdx).trimEnd()
        val after = existing.substring(endIdx + TOML_END.length).trimStart()
        return when {
            before.isEmpty() && after.isEmpty() -> ""
            before.isEmpty() -> "$after\n"
            after.isEmpty() -> "$before\n"
            else -> "$before\n\n$after\n"
        }
    }

    internal fun registerCodexToml(guestHomeRoot: File, url: String, token: String) =
        writeCodexToml(guestHomeRoot) { upsertCodexToml(it, url, token) }

    internal fun unregisterCodexToml(guestHomeRoot: File) {
        val config = File(guestHomeRoot, ".codex/config.toml")
        if (!config.isFile) return
        writeCodexToml(guestHomeRoot, ::removeCodexToml)
    }

    private fun writeCodexToml(guestHomeRoot: File, transform: (String) -> String) {
        val config = File(guestHomeRoot, ".codex/config.toml")
        config.parentFile?.mkdirs()
        val current = if (config.isFile) config.readText() else ""
        val updated = transform(current)
        if (updated == current && config.isFile) return
        val tmp = File(config.parentFile, "${config.name}.tmp")
        tmp.writeText(updated)
        if (!tmp.renameTo(config)) {
            tmp.copyTo(config, overwrite = true)
            tmp.delete()
        }
    }
}
