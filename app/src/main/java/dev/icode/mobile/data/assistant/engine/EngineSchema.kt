package dev.icode.mobile.data.assistant.engine

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.domain.AssistantEffort
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * JSON Schema encoders (standard JSON Schema and Gemini uppercase schema), unreadable-argument
 * wrapping so truncated calls never crash a turn, and leading `<think>…</think>` splitting.
 */
internal object EngineSchema {
    /** Standard JSON Schema object for OpenAI, OpenRouter, DeepSeek, Anthropic, and Ollama tools. */
    fun schemaOf(parameters: List<AssistantParameter>): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
            parameters.forEach { param -> put(param.name, typeSchema(param.type, param.description)) }
        })
        val required = parameters.filter { it.required }.map { it.name }
        if (required.isNotEmpty()) put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
    }

    /** Gemini OpenAPI-subset schema: uppercase types, omitting boolean `additionalProperties`. */
    fun geminiSchemaOf(parameters: List<AssistantParameter>): JsonObject = buildJsonObject {
        put("type", "OBJECT")
        put("properties", buildJsonObject {
            parameters.forEach { param -> put(param.name, geminiTypeSchema(param.type, param.description)) }
        })
        val required = parameters.filter { it.required }.map { it.name }
        if (required.isNotEmpty()) put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
    }

    private fun typeSchema(type: AssistantParameterType, description: String): JsonObject = buildJsonObject {
        when (type) {
            AssistantParameterType.Text -> put("type", "string")
            AssistantParameterType.Integer -> put("type", "integer")
            AssistantParameterType.Boolean -> put("type", "boolean")
            AssistantParameterType.Number -> put("type", "number")
            AssistantParameterType.Null -> put("type", "null")
            is AssistantParameterType.Choice -> {
                put("type", "string")
                put("enum", buildJsonArray { type.values.forEach { add(JsonPrimitive(it)) } })
            }
            is AssistantParameterType.Items -> {
                put("type", "array")
                put("items", typeSchema(type.of, ""))
            }
            is AssistantParameterType.Fields -> {
                put("type", "object")
                put("properties", buildJsonObject {
                    type.fields.forEach { field -> put(field.name, typeSchema(field.type, field.description)) }
                })
                val required = type.fields.filter { it.required }.map { it.name }
                if (required.isNotEmpty()) put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
                type.more?.let { put("additionalProperties", typeSchema(it, "")) }
            }
            is AssistantParameterType.OneOf -> {
                put("anyOf", buildJsonArray {
                    type.options.forEach { option -> add(typeSchema(option.type, option.description)) }
                })
            }
        }
        if (description.isNotBlank()) put("description", description)
    }

    private fun geminiTypeSchema(type: AssistantParameterType, description: String): JsonObject = buildJsonObject {
        when (type) {
            AssistantParameterType.Text, AssistantParameterType.Null -> put("type", "STRING")
            AssistantParameterType.Integer -> put("type", "INTEGER")
            AssistantParameterType.Boolean -> put("type", "BOOLEAN")
            AssistantParameterType.Number -> put("type", "NUMBER")
            is AssistantParameterType.Choice -> {
                put("type", "STRING")
                put("enum", buildJsonArray { type.values.forEach { add(JsonPrimitive(it)) } })
            }
            is AssistantParameterType.Items -> {
                put("type", "ARRAY")
                put("items", geminiTypeSchema(type.of, ""))
            }
            is AssistantParameterType.Fields -> {
                put("type", "OBJECT")
                put("properties", buildJsonObject {
                    type.fields.forEach { field -> put(field.name, geminiTypeSchema(field.type, field.description)) }
                })
                val required = type.fields.filter { it.required }.map { it.name }
                if (required.isNotEmpty()) put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
            }
            is AssistantParameterType.OneOf -> {
                val first = type.options.firstOrNull()?.type ?: AssistantParameterType.Text
                val mapped = geminiTypeSchema(first, "")
                mapped.forEach { (key, value) -> put(key, value) }
            }
        }
        if (description.isNotBlank()) put("description", description)
    }

    /** [arguments] unchanged when a JSON object, `"{}"` when blank, or wrapped in an object carrying the raw string. */
    fun readable(arguments: String): String = when {
        arguments.isBlank() -> NONE
        parseJsonElement(arguments) is JsonObject -> arguments
        else -> JsonObject(mapOf(UNREADABLE_KEY to JsonPrimitive(arguments))).toString()
    }

    /** The raw string written by the model when [arguments] is a wrapped unreadable carrier; null otherwise. */
    fun unreadable(arguments: String): String? {
        val carried = (parseJsonElement(arguments) as? JsonObject)?.takeIf { it.size == 1 }?.get(UNREADABLE_KEY)
        return (carried as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    }

    /** What the model reads when a call's arguments were not a complete JSON object. */
    fun refusal(written: String): String =
        "The call did not run: its arguments were not a complete JSON object (${written.length} characters, ending " +
            "“${written.takeLast(SHOWN_END)}”). A long call is cut at the output limit: write long content in parts — " +
            "a file with write_file, then a short command that runs it."

    /** Leading `<think>…</think>` split into reasoning and answer; an unclosed block is all reasoning. */
    fun thinking(text: String): Pair<String, String> {
        if (!text.startsWith(THINK_OPEN)) return "" to text
        val end = text.indexOf(THINK_CLOSE)
        if (end < 0) return text.removePrefix(THINK_OPEN).trim() to ""
        return text.substring(THINK_OPEN.length, end).trim() to text.substring(end + THINK_CLOSE.length).trim()
    }

    fun parseJsonObject(text: String): JsonObject? = parseJsonElement(text) as? JsonObject

    fun parseJsonElement(text: String): JsonElement? = runCatching { Json.parseToJsonElement(text) }.getOrNull()

    fun isJsonArray(element: JsonElement?): Boolean = element is JsonArray

    fun dataUrl(mime: String, bytes: ByteArray): String =
        "data:$mime;base64,${Base64.getEncoder().encodeToString(bytes)}"

    fun effortLevel(effort: AssistantEffort): String = when (effort) {
        AssistantEffort.Minimal -> "minimal"
        AssistantEffort.Low -> "low"
        AssistantEffort.Medium -> "medium"
        AssistantEffort.High, AssistantEffort.Max, AssistantEffort.On -> "high"
    }

    private const val UNREADABLE_KEY = "icode_unreadable_arguments"
    private const val NONE = "{}"
    private const val SHOWN_END = 80
    private const val THINK_OPEN = "<think>"
    private const val THINK_CLOSE = "</think>"
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
