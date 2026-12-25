package dev.icode.mobile.data.agents

import java.net.URLEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** Shared lenient JSON parser and safe accessors for `icode-agentd` payloads. */
internal object AgentdJson {
    val parser = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    fun parseObject(text: String): JsonObject {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return JsonObject(emptyMap())
        return parser.parseToJsonElement(trimmed) as? JsonObject
            ?: throw IllegalStateException("Expected JSON object from agentd")
    }

    fun encodeQuery(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    fun appendTokenQuery(path: String, token: String): String {
        val sep = if ('?' in path) '&' else '?'
        return "$path${sep}token=${encodeQuery(token)}"
    }
}

internal fun JsonElement?.asObj(): JsonObject? = this as? JsonObject
internal fun JsonElement?.asArr(): JsonArray? = this as? JsonArray
internal fun JsonObject?.obj(key: String): JsonObject? = this?.get(key) as? JsonObject
internal fun JsonObject?.arr(key: String): JsonArray? = this?.get(key) as? JsonArray
internal fun JsonObject?.str(key: String): String? = (this?.get(key) as? JsonPrimitive)?.contentOrNull
internal fun JsonObject?.bool(key: String): Boolean? = (this?.get(key) as? JsonPrimitive)?.booleanOrNull
internal fun JsonObject?.int(key: String): Int? = (this?.get(key) as? JsonPrimitive)?.intOrNull
internal fun JsonObject?.long(key: String): Long? = (this?.get(key) as? JsonPrimitive)?.longOrNull
