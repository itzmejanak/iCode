package dev.icode.mobile.data.capabilities

import dev.icode.mobile.data.assistant.AssistantHandedOn
import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import org.json.JSONArray
import org.json.JSONObject

/** What [SetupTool] can be asked: an act in an area of iCode's settings, and the tool that does it. As text, how a model is told to ask it. */
internal enum class SetupCall(val area: String, val act: String, val tool: AssistantToolName) {
    ModelsList("models", "list", AssistantToolName.ListAssistantProviders),
    ModelsAvailable("models", "available", AssistantToolName.ListAssistantModels),
    ModelsSave("models", "save", AssistantToolName.SaveAssistantProvider),
    ModelsRemove("models", "remove", AssistantToolName.RemoveAssistantProvider),
    SpeechList("speech", "list", AssistantToolName.ListSpeechProviders),
    SpeechSave("speech", "save", AssistantToolName.SaveSpeechProvider),
    SpeechRemove("speech", "remove", AssistantToolName.RemoveSpeechProvider),
    McpList("mcp", "list", AssistantToolName.ListMcpServers),
    McpSave("mcp", "save", AssistantToolName.SaveMcpServer),
    McpRemove("mcp", "remove", AssistantToolName.RemoveMcpServer),
    LanguagesList("languages", "list", AssistantToolName.ListLanguageServices),
    LanguagesSave("languages", "save", AssistantToolName.SaveLanguageService),
    LanguagesRemove("languages", "remove", AssistantToolName.RemoveLanguageService),
    LanguagesControl("languages", "control", AssistantToolName.ControlLanguageService),
    RuntimeList("runtime", "list", AssistantToolName.ListRuntimeTools),
    RuntimeChange("runtime", "change", AssistantToolName.ManageRuntimeTools),
    RulesList("rules", "list", AssistantToolName.GetAgentPolicy),
    RulesSave("rules", "save", AssistantToolName.SetAgentPolicy),
    PhoneList("phone", "list", AssistantToolName.PhoneCapabilities),
    ;

    override fun toString(): String = "${SetupTool.NAME} (area $area, act $act)"
}

/**
 * Everything the assistant sets up in iCode, behind one tool (docs/phone-control-steps.md, 5.9). It does nothing
 * itself: a call is handed on to the tool that did it alone before, which the gate then asks about as ever.
 * An area's *list* also tells what its other acts take, so nothing of that is sent with every message.
 */
internal class SetupTool private constructor(private val behind: Map<SetupCall, AssistantTool>) : AssistantTool {
    override val name = NAME
    override val kind = if (behind.values.all { it.kind == AssistantToolKind.Read }) AssistantToolKind.Read else AssistantToolKind.Change
    override val asksAlways = kind != AssistantToolKind.Read
    override val reading: AssistantTool? get() = behind.mapNotNull { (call, tool) -> tool.reading?.let { call to it } }.toMap().takeIf { it.isNotEmpty() }?.let(::SetupTool)

    override val description = "iCode's own settings, the same ones the user has on its Settings pages. Areas and their acts: " +
        areas().joinToString("; ") { area -> "$area, ${ABOUT.getValue(area)} (${acts(area).joinToString()})" } +
        ". Call list first: it shows the area as it is" +
        (if (kind == AssistantToolKind.Read) "." else ", and what its other acts take. The user is asked before anything is changed.")

    override val parameters = listOf(
        AssistantParameter(AREA, "What it is about", AssistantParameterType.Choice(areas())),
        AssistantParameter(ACT, "What to do there", AssistantParameterType.Choice(behind.keys.map { it.act }.distinct())),
    ) + behind.flatMap { (call, tool) -> tool.parameters.map { it to call.area } }.groupBy { it.first.name }.map { (name, same) ->
        AssistantParameter(name, same.map { it.second }.distinct().joinToString(), typeOf(same.map { it.first.type }), required = false)
    }

    override fun kindOf(arguments: JSONObject): AssistantToolKind = asked(arguments) { tool, given -> tool.kindOf(given) } ?: AssistantToolKind.Read
    override fun summary(arguments: JSONObject): String = asked(arguments) { tool, given -> tool.summary(given) } ?: "Look at iCode's settings"
    override fun file(arguments: JSONObject): String? = asked(arguments) { tool, given -> tool.file(given) }
    override fun command(arguments: JSONObject): String? = asked(arguments) { tool, given -> tool.command(given) }

    private fun <T : Any> asked(arguments: JSONObject, what: (AssistantTool, JSONObject) -> T?): T? =
        runCatching { handsOn(arguments).let { what(it.tool, it.arguments) } }.getOrNull()

    override fun handsOn(arguments: JSONObject): AssistantHandedOn {
        val area = arguments.optString(AREA).trim().lowercase()
        if (area !in areas()) throw AssistantToolException("area is one of ${areas().joinToString()}")
        val act = arguments.optString(ACT).trim().lowercase()
        val here = behind.filterKeys { it.area == area }
        val tool = here.entries.firstOrNull { it.key.act == act }?.value ?: throw AssistantToolException("In $area, act is one of ${acts(area).joinToString()}")
        val given = JSONObject(arguments.toString()).apply { remove(AREA); remove(ACT) }
        val takes = tool.parameters.map { it.name }
        val strange = given.keys().asSequence().toList().filter { it !in takes }
        // What some models write for every field they leave out.
        strange.filterNot { empty(given.opt(it)) }.takeIf { it.isNotEmpty() }?.let { wrong ->
            throw AssistantToolException("$area $act does not take ${wrong.joinToString()}" + if (takes.isEmpty()) ": it takes no field" else ", only ${takes.joinToString()}")
        }
        strange.forEach(given::remove)
        return AssistantHandedOn(if (act == LIST) Listing(tool, here) else tool, given)
    }

    override suspend fun run(arguments: JSONObject): String = handsOn(arguments).let { it.tool.run(it.arguments) }

    private fun areas(): List<String> = behind.keys.map { it.area }.distinct()

    private fun acts(area: String): List<String> = behind.keys.filter { it.area == area }.map { it.act }

    /** An area's list, and what is taken by each act [here]. */
    private class Listing(private val list: AssistantTool, private val here: Map<SetupCall, AssistantTool>) : AssistantTool by list {
        override suspend fun run(arguments: JSONObject): String = listOf(list.run(arguments)).plus(
            here.filter { (call, tool) -> call.act != LIST || tool.parameters.isNotEmpty() }.map { (call, tool) ->
                (listOf(if (call.act == LIST) "$call also takes:" else "$call: ${tool.description}") + tool.parameters.map(::said)).joinToString("\n")
            },
        ).joinToString("\n\n")

        private fun said(field: AssistantParameter): String {
            val notes = listOfNotNull("needed".takeIf { field.required }, kindOf(field.type)).joinToString()
            return "- ${field.name}${if (notes.isEmpty()) "" else " ($notes)"}: ${field.description}"
        }

        private fun kindOf(type: AssistantParameterType): String? = when (type) {
            is AssistantParameterType.Choice -> "one of ${type.values.joinToString()}"
            is AssistantParameterType.Items -> "a list"
            is AssistantParameterType.Fields -> "an object"
            AssistantParameterType.Boolean -> "true or false"
            AssistantParameterType.Integer, AssistantParameterType.Number -> "a number"
            else -> null
        }
    }

    companion object {
        val NAME = AssistantToolName.Setup.id
        const val AREA = "area"
        const val ACT = "act"
        private const val LIST = "list"
        private val BY_TOOL = SetupCall.entries.associateBy { it.tool.id }
        private val ABOUT = mapOf(
            "models" to "the assistant's model providers, its model, mode and effort",
            "speech" to "what hears the microphone and what reads answers aloud",
            "mcp" to "MCP servers",
            "languages" to "language servers",
            "runtime" to "the Linux tools iCode installs",
            "rules" to "the rules iCode's assistant and agents work by",
            "phone" to "what phone control can do now",
        )

        /** [tools], with those that set up iCode behind one. */
        fun joined(tools: List<AssistantTool>): List<AssistantTool> {
            val (setup, own) = tools.partition { it.name in BY_TOOL }
            return if (setup.isEmpty()) own else own + SetupTool(setup.associateBy { BY_TOOL.getValue(it.name) }.toSortedMap())
        }

        /** One type for a field that several tools take by the same name. */
        private fun typeOf(types: List<AssistantParameterType>): AssistantParameterType {
            types.distinct().singleOrNull()?.let { return it }
            val choices = types.filterIsInstance<AssistantParameterType.Choice>()
            return if (choices.size == types.size) AssistantParameterType.Choice(choices.flatMap { it.values }.distinct()) else AssistantParameterType.Text
        }

        private fun empty(value: Any?): Boolean = when (value) {
            null, JSONObject.NULL -> true
            is String -> value.isBlank()
            is JSONArray -> value.length() == 0
            is JSONObject -> value.length() == 0
            else -> false
        }
    }
}
