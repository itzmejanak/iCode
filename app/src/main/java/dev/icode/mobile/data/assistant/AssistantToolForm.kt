package dev.icode.mobile.data.assistant

import org.json.JSONArray
import org.json.JSONObject

/**
 * The fields a tool takes, told to a model that did not know them. Some coding agents hand their model a tool's
 * name alone, to look up the rest when it needs it (Codex does), and a model that does not look guesses.
 */
internal object AssistantToolForm {
    /**
     * Why [arguments] cannot be what [name] takes, with the fields it does take: one it needs is missing, where one it
     * does not have was given. Null for anything else, which the tool itself explains best.
     */
    fun misnamed(name: String, parameters: List<AssistantParameter>, arguments: JSONObject): String? =
        misnamed(parameters, arguments, "")?.let { "$it\n$name takes ${form(parameters)}" }

    private fun misnamed(fields: List<AssistantParameter>, given: JSONObject, where: String): String? {
        val missing = fields.filter { it.required && given.isNull(it.name) }.map { it.name }
        val unknown = given.keys().asSequence().toList() - fields.map { it.name }.toSet()
        if (missing.isNotEmpty() && unknown.isNotEmpty()) {
            return "${where.ifEmpty { "It" }} needs ${missing.joinToString { "“$it”" }}, and there is no ${unknown.joinToString { "“$it”" }}."
        }
        return fields.firstNotNullOfOrNull { misnamed(it.type, given.opt(it.name), if (where.isEmpty()) it.name else "$where.${it.name}") }
    }

    private fun misnamed(type: AssistantParameterType, given: Any?, where: String): String? = when {
        type is AssistantParameterType.Fields && type.more == null && given is JSONObject -> misnamed(type.fields, given, where)
        type is AssistantParameterType.Items && given is JSONArray -> (0 until given.length()).firstNotNullOfOrNull { misnamed(type.of, given.opt(it), "$where[$it]") }
        else -> null
    }

    private fun form(fields: List<AssistantParameter>): String =
        fields.joinToString(prefix = "{", postfix = "}") { "${it.name}${if (it.required) "" else "?"}: ${form(it.type)}" }

    private fun form(type: AssistantParameterType): String = when (type) {
        AssistantParameterType.Text -> "text"
        AssistantParameterType.Integer -> "integer"
        AssistantParameterType.Number -> "number"
        AssistantParameterType.Boolean -> "true | false"
        AssistantParameterType.Null -> "null"
        is AssistantParameterType.Choice -> type.values.joinToString(" | ")
        is AssistantParameterType.Items -> "[${form(type.of)}]"
        is AssistantParameterType.Fields -> form(type.fields)
        is AssistantParameterType.OneOf -> type.options.joinToString(" | ") { form(it.type) }
    }
}
