package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.domain.AgentModeOption
import dev.icode.mobile.domain.AgentModelOption
import dev.icode.mobile.domain.AgentPendingAction
import dev.icode.mobile.domain.AgentSlashCommand
import dev.icode.mobile.domain.AgentSlashKind
import dev.icode.mobile.domain.CodingAgentKind
import java.security.SecureRandom
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * OpenCode v2 wire-format helpers: sortable prefixed IDs (`ses_...`, `msg_...`), model refs,
 * variant normalization, catalog parsers, and SSE event state folding.
 */
internal object OpenCodeWire {
    private const val BASE62 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    private val random = SecureRandom()
    private var lastMs = 0L
    private var counter = 0L

    /**
     * Generates an ID in OpenCode v2's format (`<prefix>_<12 hex time><14 base62>`).
     * Sessions use [descending] = `true` (newest first); messages use `false` (oldest first).
     */
    @Synchronized
    fun newId(prefix: String, descending: Boolean): String {
        val now = System.currentTimeMillis()
        if (now != lastMs) {
            lastMs = now
            counter = 0L
        }
        counter++
        var value = now * 0x1000L + counter
        if (descending) value = value.inv()
        val hex = StringBuilder(12)
        for (i in 5 downTo 0) hex.append(String.format("%02x", (value shr (i * 8)) and 0xff))
        val rnd = StringBuilder(14)
        repeat(14) { rnd.append(BASE62[random.nextInt(BASE62.length)]) }
        return "${prefix}_$hex$rnd"
    }

    /** Normalizes UI labels like `"Auto"` / `"default"` / blank to `null` (model default). */
    fun normalizeVariant(variant: String?): String? =
        variant?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals("default", ignoreCase = true) && !it.equals("auto", ignoreCase = true)
        }

    /** OpenCode v2 model reference: `{"id": ..., "providerID": ..., "variant"?: ...}`. */
    fun modelRefJson(modelId: String, variant: String? = null): JsonObject? {
        val slash = modelId.indexOf('/')
        if (slash <= 0 || slash == modelId.lastIndex) return null
        val normalized = normalizeVariant(variant)
        return buildJsonObject {
            put("id", modelId.substring(slash + 1))
            put("providerID", modelId.substring(0, slash))
            if (normalized != null) put("variant", normalized)
        }
    }

    fun parseModels(data: JsonArray, providerNames: Map<String, String>, defaultId: String?): List<AgentModelOption> =
        data.mapNotNull { el ->
            val obj = el.asObj() ?: return@mapNotNull null
            if ((obj.str("type") ?: "chat") != "chat") return@mapNotNull null
            if (obj.bool("enabled") == false || obj.str("status") == "deprecated") return@mapNotNull null
            val providerId = obj.str("providerID") ?: obj.str("provider").orEmpty()
            val modelId = obj.str("id") ?: obj.str("modelID") ?: return@mapNotNull null
            val fullId = if (providerId.isNotBlank() && !modelId.contains('/')) "$providerId/$modelId" else modelId
            val variants = obj.arr("variants")?.mapNotNull {
                it.asObj()?.str("id") ?: (it as? JsonPrimitive)?.content
            }.orEmpty()
            val caps = obj.obj("capabilities")
            val inputCaps = caps?.arr("input")
            val images = inputCaps?.any { (it as? JsonPrimitive)?.content?.startsWith("image") == true }
                ?: caps?.bool("image")
                ?: caps?.bool("images")
                ?: false
            val reasoning = caps?.bool("reasoning") == true ||
                obj.obj("compatibility")?.str("reasoningField") != null ||
                variants.isNotEmpty()
            AgentModelOption(
                id = fullId,
                name = obj.str("name") ?: modelId,
                provider = providerNames[providerId] ?: providerId,
                variants = variants,
                images = images,
                reasoning = reasoning,
                contextWindow = obj.obj("limit")?.long("context") ?: obj.long("contextWindow"),
                isDefault = fullId == defaultId,
            )
        }.sortedWith(compareBy({ !it.isDefault }, { it.provider.lowercase() }, { it.name.lowercase() }))

    fun parseModes(data: JsonArray?): List<AgentModeOption> =
        data.orEmpty().mapNotNull { el ->
            val obj = el.asObj() ?: return@mapNotNull null
            if (obj.bool("hidden") == true || obj.str("mode") == "subagent") return@mapNotNull null
            val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            AgentModeOption(id = id, name = obj.str("name") ?: id, description = obj.str("description").orEmpty())
        }

    fun parseCommands(data: JsonArray?): List<AgentSlashCommand> =
        data.orEmpty().mapNotNull { el ->
            val obj = el.asObj() ?: return@mapNotNull null
            val name = obj.str("name")?.trim()?.removePrefix("/")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val hint = obj.str("argumentHint") ?: obj.str("argument_hint") ?: obj.obj("input")?.str("hint")
                ?: obj.arr("hints")?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) }?.joinToString(" ").orEmpty()
            AgentSlashCommand(name = name, description = obj.str("description").orEmpty(), argumentHint = hint, kind = AgentSlashKind.Command)
        }.distinctBy { it.name.lowercase() }

    fun parseSkills(data: JsonArray?, cmdNames: Set<String>): List<AgentSlashCommand> =
        data.orEmpty().mapNotNull { el ->
            val obj = el.asObj() ?: return@mapNotNull null
            val id = (obj.str("id") ?: obj.str("name"))?.trim()?.removePrefix("/")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            if (id.lowercase() in cmdNames) return@mapNotNull null
            val desc = obj.str("description").orEmpty().lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
            val hint = obj.str("argumentHint") ?: obj.str("argument_hint") ?: obj.obj("input")?.str("hint") ?: "what to do"
            AgentSlashCommand(name = id, description = desc, argumentHint = hint, kind = AgentSlashKind.Skill)
        }.distinctBy { it.name.lowercase() }.sortedBy { it.name.lowercase() }

    fun contentText(content: JsonArray?): String =
        content?.mapNotNull { it.asObj()?.str("text") }?.joinToString("\n").orEmpty()

    fun extractOpenCodeTokens(obj: JsonObject?): Long? {
        val t = obj ?: return null
        val total = (t.long("input") ?: 0L) + (t.obj("cache")?.long("read") ?: 0L) + (t.obj("cache")?.long("write") ?: 0L)
        if (total > 0L) return total
        return t.long("inputTokens")?.takeIf { it > 0L } ?: t.long("totalTokens")?.takeIf { it > 0L }
    }

    fun permissionDetail(payload: JsonObject): String {
        val resources = payload.arr("resources")
            ?.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) }
            .orEmpty()
        return if (resources.isNotEmpty()) resources.joinToString(", ")
        else payload.str("description") ?: payload.str("pattern").orEmpty()
    }
}

/** Per-turn OpenCode v2 SSE accumulator keeping `OpenCodeDriver` concise and readable. */
internal class OpenCodeTurnState(
    private val sessionId: String,
    cwd: String,
    private val listener: AgentTurnListener,
    private val toolLookup: (String) -> AssistantTool? = { null },
) {
    private val acc = AgentTurnAccumulator(cwd, listener, toolLookup)
    var failedMessage: String? = null
        private set
    var sawUsage: Boolean = false
        private set

    fun finalText(): String = acc.currentText()
    fun finalReasoning(): String = acc.currentReasoning()

    /** Applies one SSE event; returns `true` when the turn has ended. */
    fun apply(type: String, payload: JsonObject): Boolean {
        OpenCodeWire.extractOpenCodeTokens(payload.obj("tokens") ?: payload.obj("usage"))?.let { tokens ->
            sawUsage = true
            listener.onUsage(tokens)
        }
        when (type) {
            "session.text.delta" -> acc.appendText(payload.str("delta").orEmpty(), (payload.long("ordinal") ?: 0L).toString())
            "session.text.ended" -> payload.str("text")?.let { acc.setText(it, (payload.long("ordinal") ?: 0L).toString()) }
            "session.reasoning.delta" -> acc.appendReasoning(payload.str("delta").orEmpty(), (payload.long("ordinal") ?: 0L).toString())
            "session.reasoning.ended" -> payload.str("text")?.let { acc.setReasoning(it, (payload.long("ordinal") ?: 0L).toString()) }
            "session.tool.input.started" -> {
                val id = payload.str("id") ?: return false
                val name = payload.str("name") ?: acc.toolName(id) ?: "tool"
                acc.rememberToolMeta(id, name)
                listener.onStep("Running ${AgentEventParser.humanToolStep(name, toolLookup = toolLookup)}…")
            }
            "session.tool.input.ended" -> {
                val id = payload.str("id") ?: return false
                val name = acc.toolName(id) ?: "tool"
                payload.str("text")?.let { raw ->
                    runCatching { AgentdJson.parseObject(raw) }.getOrNull()?.let { acc.rememberToolMeta(id, name, it) }
                }
            }
            "session.tool.called" -> {
                val id = payload.str("id") ?: return false
                val name = payload.str("name") ?: acc.toolName(id) ?: "tool"
                acc.recordToolCall(id, name, payload.obj("input") ?: acc.toolInput(id))
            }
            "session.tool.progress" -> {
                val md = payload.obj("metadata")
                val out = md?.str("output") ?: md?.str("stdout")
                if (!out.isNullOrBlank()) listener.onStep(out.lineSequence().lastOrNull { it.isNotBlank() }?.take(80).orEmpty())
            }
            "session.tool.success", "session.tool.failed" -> {
                val id = payload.str("id") ?: return false
                val name = payload.str("name") ?: acc.toolName(id) ?: "tool"
                acc.recordToolCall(id, name, acc.toolInput(id), reportStep = false)
                val failed = type == "session.tool.failed"
                val out = if (failed) payload.obj("error")?.str("message") ?: OpenCodeWire.contentText(payload.arr("content"))
                else OpenCodeWire.contentText(payload.arr("content"))
                acc.recordToolResult(id, name, out, failed, payload.arr("structuredPatch"))
            }
            "permission.asked", "permission.updated" -> {
                val reqId = payload.str("id") ?: return false
                val action = payload.str("action")?.takeIf { it.isNotBlank() }
                listener.onApprovalNeeded(
                    AgentPendingAction(
                        id = reqId,
                        agent = CodingAgentKind.OpenCode,
                        chatId = sessionId,
                        kind = "approval",
                        title = action?.let { "Allow $it?" } ?: payload.str("title") ?: "Permission needed",
                        detail = OpenCodeWire.permissionDetail(payload),
                    ),
                )
            }
            "form.created" -> {
                val f = payload.obj("form") ?: return false
                val structured = AgentQuestionBridge.fromOpenCode(sessionId, f)
                if (structured != null) {
                    listener.onQuestionNeeded(structured)
                } else {
                    val fid = f.str("id") ?: return false
                    listener.onApprovalNeeded(
                        AgentPendingAction(
                            id = fid,
                            agent = CodingAgentKind.OpenCode,
                            chatId = sessionId,
                            kind = "question",
                            title = f.str("title")?.ifBlank { null } ?: "Question needed",
                            detail = f.arr("fields")?.mapNotNull { it.asObj()?.str("label") ?: it.asObj()?.str("prompt") }?.joinToString(" · ").orEmpty(),
                        ),
                    )
                }
            }
            "permission.replied" -> (payload.str("requestID") ?: payload.str("id"))?.let(listener::onApprovalResolved)
            "form.replied", "form.cancelled" -> (payload.str("formID") ?: payload.str("id") ?: payload.obj("form")?.str("id"))?.let(listener::onApprovalResolved)
            "session.execution.failed" -> {
                failedMessage = payload.obj("error")?.str("message") ?: "OpenCode turn failed"
                return true
            }
            "session.execution.succeeded", "session.execution.interrupted", "session.idle" -> return true
        }
        return false
    }
}
