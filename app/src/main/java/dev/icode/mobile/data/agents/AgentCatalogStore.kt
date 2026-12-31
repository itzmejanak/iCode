package dev.icode.mobile.data.agents

import dev.icode.mobile.domain.AgentCatalog
import dev.icode.mobile.domain.AgentModeOption
import dev.icode.mobile.domain.AgentModelOption
import dev.icode.mobile.domain.CodingAgentKind
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * What each agent last offered, kept for iCode's next start: an agent answers only some seconds after it, and until
 * then its model would have no name, levels, modes or context size. A file that cannot be read counts as none.
 */
internal class AgentCatalogStore(private val file: File) {
    private var saved: Map<CodingAgentKind, AgentCatalog>? = null

    @Synchronized fun load(): Map<CodingAgentKind, AgentCatalog> = saved ?: read().also { saved = it }

    /** Writes only what changed; a write that fails costs no more than the names at the next start. */
    @Synchronized fun save(kind: CodingAgentKind, catalog: AgentCatalog) {
        val before = load()
        if (before[kind] == catalog) return
        val next = before + (kind to catalog)
        saved = next
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(buildJsonObject { next.forEach { (agent, of) -> put(agent.id, encode(of)) } }.toString())
            if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
        }
    }

    private fun read(): Map<CodingAgentKind, AgentCatalog> = runCatching {
        if (!file.isFile) return emptyMap()
        AgentdJson.parseObject(file.readText()).entries.mapNotNull { (id, of) ->
            val kind = CodingAgentKind.of(id) ?: return@mapNotNull null
            kind to decode(of.asObj() ?: return@mapNotNull null)
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun encode(catalog: AgentCatalog): JsonObject = buildJsonObject {
        putJsonArray("models") {
            catalog.models.forEach { model ->
                addJsonObject {
                    put("id", model.id)
                    put("name", model.name)
                    put("provider", model.provider)
                    putJsonArray("variants") { model.variants.forEach { add(it) } }
                    put("images", model.images)
                    put("reasoning", model.reasoning)
                    model.contextWindow?.let { put("context", it) }
                    model.maxOutput?.let { put("output", it) }
                    model.inputLimit?.let { put("input", it) }
                    put("default", model.isDefault)
                }
            }
        }
        putJsonArray("modes") {
            catalog.modes.forEach { mode ->
                addJsonObject { put("id", mode.id); put("name", mode.name); put("description", mode.description) }
            }
        }
    }

    private fun decode(json: JsonObject) = AgentCatalog(
        models = json.arr("models").orEmpty().mapNotNull { element ->
            val model = element.asObj() ?: return@mapNotNull null
            AgentModelOption(
                id = model.str("id") ?: return@mapNotNull null,
                name = model.str("name").orEmpty(),
                provider = model.str("provider").orEmpty(),
                variants = model.arr("variants").orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
                images = model.bool("images") ?: true,
                reasoning = model.bool("reasoning") == true,
                contextWindow = model.long("context"),
                maxOutput = model.long("output"),
                inputLimit = model.long("input"),
                isDefault = model.bool("default") == true,
            )
        },
        modes = json.arr("modes").orEmpty().mapNotNull { element ->
            val mode = element.asObj() ?: return@mapNotNull null
            AgentModeOption(mode.str("id") ?: return@mapNotNull null, mode.str("name").orEmpty(), mode.str("description").orEmpty())
        },
    )
}
