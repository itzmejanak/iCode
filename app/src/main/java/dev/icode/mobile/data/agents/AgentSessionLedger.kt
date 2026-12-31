package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentQueuedMessage
import dev.icode.mobile.domain.CodingAgentKind
import java.io.File
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Persisted remote session mapping and replay cursor for one `(agent, workspace, iCodeSessionId)`. */
internal data class AgentSessionRecord(
    val remoteSessionId: String,
    val lastSeq: Long = 0L,
)

/** Snapshot restored from [AgentSessionLedger] on app start. */
internal data class AgentLedgerSnapshot(
    val activeAgent: CodingAgentKind? = null,
    val selectedModel: Map<CodingAgentKind, String> = emptyMap(),
    val selectedMode: Map<CodingAgentKind, String> = emptyMap(),
    val selectedEffort: Map<CodingAgentKind, String> = emptyMap(),
    val sessions: Map<AgentSessionKey, AgentSessionRecord> = emptyMap(),
    val queued: Map<String, List<AgentQueuedMessage>> = emptyMap(),
    val disabledMcpAgents: Set<CodingAgentKind> = emptySet(),
    /** True once the user explicitly picks (or clears) the active agent; auto-activation never overrides it. */
    val choiceMade: Boolean = false,
)

internal data class AgentSessionKey(
    val agent: CodingAgentKind,
    val workspace: String?,
    val session: String,
)

/**
 * Durable atomic JSON store for external coding-agent preferences, remote session IDs, stream
 * replay cursors (`lastSeq`), and queued follow-up messages across app restarts.
 */
internal class AgentSessionLedger(private val file: File) {
    private val lock = Any()
    private var state: AgentLedgerSnapshot = loadLocked()

    /** In a file of its own: this one is written with every step of an answer. */
    val catalogs = AgentCatalogStore(File(file.parentFile, "${file.nameWithoutExtension}-catalogs.json"))

    fun snapshot(): AgentLedgerSnapshot = synchronized(lock) { state }

    fun setActiveAgent(kind: CodingAgentKind?, explicit: Boolean = true) =
        mutate { it.copy(activeAgent = kind, choiceMade = it.choiceMade || explicit) }

    fun hasExplicitChoice(): Boolean = synchronized(lock) { state.choiceMade }

    fun setModel(kind: CodingAgentKind, modelId: String) =
        mutate { it.copy(selectedModel = it.selectedModel + (kind to modelId)) }

    fun setMode(kind: CodingAgentKind, mode: String) =
        mutate { it.copy(selectedMode = it.selectedMode + (kind to mode)) }

    fun setEffort(kind: CodingAgentKind, effort: String) =
        mutate { it.copy(selectedEffort = it.selectedEffort + (kind to effort)) }

    fun isMcpDisabled(kind: CodingAgentKind): Boolean =
        synchronized(lock) { kind in state.disabledMcpAgents }

    fun setMcpEnabled(kind: CodingAgentKind, enabled: Boolean) = mutate { cur ->
        val next = if (enabled) cur.disabledMcpAgents - kind else cur.disabledMcpAgents + kind
        cur.copy(disabledMcpAgents = next)
    }

    fun sessionOf(agent: CodingAgentKind, workspace: String?, session: String): AgentSessionRecord? =
        synchronized(lock) { state.sessions[AgentSessionKey(agent, workspace, session)] }

    /** Finds the owning agent session record for `(workspace, session)`, preferring [preferred]. */
    fun findSessionOwner(workspace: String?, session: String, preferred: CodingAgentKind?): Pair<CodingAgentKind, AgentSessionRecord>? = synchronized(lock) {
        if (preferred != null) state.sessions[AgentSessionKey(preferred, workspace, session)]?.let { return@synchronized preferred to it }
        state.sessions.entries.firstOrNull { (k, _) -> k.workspace == workspace && k.session == session }?.let { it.key.agent to it.value }
    }

    fun saveSession(agent: CodingAgentKind, workspace: String?, session: String, remoteSessionId: String, lastSeq: Long = 0L) =
        mutate { cur ->
            val key = AgentSessionKey(agent, workspace, session)
            val prev = cur.sessions[key]
            val keptSeq = if (prev?.remoteSessionId == remoteSessionId) maxOf(prev.lastSeq, lastSeq) else lastSeq
            cur.copy(sessions = cur.sessions + (key to AgentSessionRecord(remoteSessionId, keptSeq)))
        }

    fun updateSeq(agent: CodingAgentKind, workspace: String?, session: String, seq: Long) = mutate { cur ->
        val key = AgentSessionKey(agent, workspace, session)
        val prev = cur.sessions[key] ?: return@mutate cur
        if (seq <= prev.lastSeq) cur
        else cur.copy(sessions = cur.sessions + (key to prev.copy(lastSeq = seq)))
    }

    fun deleteSession(workspace: String?, session: String) = mutate { cur ->
        cur.copy(
            sessions = cur.sessions.filterKeys { !(it.workspace == workspace && it.session == session) },
            queued = cur.queued - session,
        )
    }

    fun workspaceMoved(from: String, to: String) = mutate { cur ->
        val movedSessions = cur.sessions.mapKeys { (k, _) -> if (k.workspace == from) k.copy(workspace = to) else k }
        val movedQueued = cur.queued.mapValues { (_, list) ->
            list.map { item -> if (item.workspace == from) item.copy(workspace = to) else item }
        }
        cur.copy(sessions = movedSessions, queued = movedQueued)
    }

    fun workspaceForgotten(location: String) = mutate { cur ->
        val keptSessions = cur.sessions.filterKeys { it.workspace != location }
        val keptQueued = cur.queued.mapValues { (_, list) -> list.filterNot { it.workspace == location } }
            .filterValues { it.isNotEmpty() }
        cur.copy(sessions = keptSessions, queued = keptQueued)
    }

    fun setQueued(session: String, items: List<AgentQueuedMessage>) = mutate { cur ->
        val next = if (items.isEmpty()) cur.queued - session else cur.queued + (session to items)
        cur.copy(queued = next)
    }

    private fun mutate(change: (AgentLedgerSnapshot) -> AgentLedgerSnapshot) = synchronized(lock) {
        val next = change(state)
        if (next != state) {
            state = next
            saveLocked(next)
        }
    }

    private fun loadLocked(): AgentLedgerSnapshot {
        if (!file.isFile) return AgentLedgerSnapshot()
        return runCatching {
            val root = AgentdJson.parseObject(file.readText())
            val active = root.str("activeAgent")?.let(CodingAgentKind::of)
            val models = decodeKindMap(root.obj("selectedModel"))
            val modes = decodeKindMap(root.obj("selectedMode"))
            val efforts = decodeKindMap(root.obj("selectedEffort"))
            val sessions = buildMap {
                root.arr("sessions")?.forEach { el ->
                    val o = el.asObj() ?: return@forEach
                    val agent = o.str("agent")?.let(CodingAgentKind::of) ?: return@forEach
                    val sid = o.str("session") ?: return@forEach
                    val remote = o.str("remoteId") ?: return@forEach
                    put(AgentSessionKey(agent, o.str("workspace"), sid), AgentSessionRecord(remote, o.long("lastSeq") ?: 0L))
                }
            }
            val queued = buildMap<String, List<AgentQueuedMessage>> {
                root.obj("queued")?.forEach { (sid, el) ->
                    val list = el.asArr()?.mapNotNull { itemEl ->
                        val o = itemEl.asObj() ?: return@mapNotNull null
                        val id = o.str("id") ?: return@mapNotNull null
                        val text = o.str("text").orEmpty()
                        val files = o.arr("attachments")?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty()
                        AgentQueuedMessage(id, o.str("workspace"), sid, text, files, o.bool("aloud") == true)
                    }.orEmpty()
                    if (list.isNotEmpty()) put(sid, list)
                }
            }
            val disabledMcp = root.arr("disabledMcp")?.mapNotNull {
                (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.let(CodingAgentKind::of)
            }.orEmpty().toSet()
            AgentLedgerSnapshot(active, models, modes, efforts, sessions, queued, disabledMcp, root.bool("choiceMade") == true)
        }.getOrDefault(AgentLedgerSnapshot())
    }

    private fun saveLocked(snapshot: AgentLedgerSnapshot) {
        val json = buildJsonObject {
            snapshot.activeAgent?.let { put("activeAgent", it.id) }
            if (snapshot.choiceMade) put("choiceMade", true)
            put("selectedModel", encodeKindMap(snapshot.selectedModel))
            put("selectedMode", encodeKindMap(snapshot.selectedMode))
            put("selectedEffort", encodeKindMap(snapshot.selectedEffort))
            put("sessions", buildJsonArray {
                snapshot.sessions.forEach { (key, rec) ->
                    add(buildJsonObject {
                        put("agent", key.agent.id)
                        key.workspace?.let { put("workspace", it) }
                        put("session", key.session)
                        put("remoteId", rec.remoteSessionId)
                        put("lastSeq", rec.lastSeq)
                    })
                }
            })
            put("queued", buildJsonObject {
                snapshot.queued.forEach { (sid, items) ->
                    put(sid, JsonArray(items.map { item ->
                        buildJsonObject {
                            put("id", item.id)
                            item.workspace?.let { put("workspace", it) }
                            put("text", item.text)
                            put("attachments", buildJsonArray { item.attachments.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
                            put("aloud", item.aloud)
                        }
                    }))
                }
            })
            if (snapshot.disabledMcpAgents.isNotEmpty()) {
                put("disabledMcp", buildJsonArray { snapshot.disabledMcpAgents.forEach { add(kotlinx.serialization.json.JsonPrimitive(it.id)) } })
            }
        }
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(json.toString())
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    private fun encodeKindMap(map: Map<CodingAgentKind, String>): JsonObject = buildJsonObject {
        map.forEach { (k, v) -> put(k.id, v) }
    }

    private fun decodeKindMap(obj: JsonObject?): Map<CodingAgentKind, String> = buildMap {
        obj?.forEach { (k, v) ->
            val kind = CodingAgentKind.of(k) ?: return@forEach
            val value = (v as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return@forEach
            put(kind, value)
        }
    }
}
