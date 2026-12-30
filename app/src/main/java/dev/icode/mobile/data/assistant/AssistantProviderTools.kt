package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.assistant.tools.textOrNull
import dev.icode.mobile.data.capabilities.BackendCapability
import dev.icode.mobile.data.capabilities.SetupCall
import dev.icode.mobile.data.capabilities.capability
import dev.icode.mobile.domain.AgentChoice
import dev.icode.mobile.domain.AssistantChoice
import dev.icode.mobile.domain.AssistantEffort
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.AssistantModelSpec
import dev.icode.mobile.domain.AssistantProvider
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.ModelChoice
import org.json.JSONArray
import org.json.JSONObject

// The agent's equal hold on LLM/model providers (Issue #62): what Settings › Assistant › Providers
// shows and does, through AssistantProviders' own operations. Keys are saved encrypted and never
// read back; every persistent change asks the user first in every permission mode.

/** Shared backend capability for LLM providers and model/mode/effort selection. */
internal fun assistantProviderCapability(providers: AssistantProviders): BackendCapability = capability(
    id = "assistant_providers",
    label = "Assistant model providers",
    // Permission mode stays user-only so the assistant cannot silently elevate itself to FullAccess.
    userOnlyBoundaries = setOf("set_permission"),
) { _, _, _ -> assistantProviderTools(providers) }

/** The tools a chat has over [providers]. */
internal fun assistantProviderTools(providers: AssistantProviders): List<AssistantTool> = listOf(
    ListAssistantProvidersTool(providers),
    ListAssistantModelsTool(providers),
    SaveAssistantProviderTool(providers),
    RemoveAssistantProviderTool(providers),
)

/** Lists all configured LLM providers, active model/commit model/mode/effort, and supported kinds. */
internal class ListAssistantProvidersTool(private val providers: AssistantProviders) : AssistantTool {
    override val name = AssistantToolName.ListAssistantProviders.id
    override val description = "Lists the assistant's configured LLM/model providers (Settings › Assistant › Providers): each provider's " +
        "id, name, kind, server address, whether its API key is set (never the key), and its configured models with capabilities, plus " +
        "the active chat model, commit-message model, mode, reasoning effort, and supported provider kinds. ${SetupCall.ModelsAvailable} " +
        "asks a provider for its models."
    override val parameters = emptyList<AssistantParameter>()
    override val kind = AssistantToolKind.Read

    override fun summary(arguments: JSONObject): String = "List the model providers"

    override suspend fun run(arguments: JSONObject): String {
        val settings = providers.settings()
        val header = buildString {
            append("active chat model: ").append(settings.choice?.let { "${it.model} (provider ${it.provider})" } ?: "none")
            append("\ncommit-message model: ").append(commitModel(settings.commitChoice))
            append("\nmode: ${settings.mode.name} · effort: ${settings.effort?.name ?: "Auto"} · permission: ${settings.permission.name}")
        }
        if (settings.providers.isEmpty()) return "$header\n\nNo model providers are configured yet. Supported kinds: ${AssistantProviderKind.entries.joinToString { it.name }}."
        return settings.providers.joinToString("\n\n", prefix = "$header\n\n") { formatProvider(it, settings.choice, settings.commitChoice as? AssistantChoice) }
    }

    private fun commitModel(choice: ModelChoice?): String =
        if (choice is AgentChoice) "${choice.model ?: "default"} (coding agent ${choice.agent.displayName})"
        else (choice as? AssistantChoice)?.let { "${it.model} (provider ${it.provider})" } ?: "follows chat model"

    private fun formatProvider(provider: AssistantProvider, active: AssistantChoice?, commit: AssistantChoice?): String = buildString {
        append(provider.id).append(" · ").append(provider.name).append(" · ").append(provider.kind.name)
        if (active?.provider == provider.id) append(" · active")
        val details = listOfNotNull(
            provider.baseUrl?.let { "url: $it" },
            if (provider.kind.needsKey || provider.hasKey) "key: ${if (provider.hasKey) "set" else "not set"}" else null,
        )
        if (details.isNotEmpty()) append("\n").append(details.joinToString(" · "))
        append("\nmodels:")
        provider.models.forEach { model ->
            append("\n- ").append(model.id)
            if (active == AssistantChoice(provider.id, model.id)) append(" (active)")
            if (commit == AssistantChoice(provider.id, model.id)) append(" (commit)")
            AssistantRules.modelSummary(model).takeIf { it.isNotEmpty() }?.let { append(" · ").append(it) }
        }
    }
}

/** Queries live models from a saved provider's server or shows iCode's built-in catalogue for a kind. */
internal class ListAssistantModelsTool(private val providers: AssistantProviders) : AssistantTool {
    override val name = AssistantToolName.ListAssistantModels.id
    override val description = "Lists available models from a saved LLM provider's server (give id from ${SetupCall.ModelsList}) or " +
        "from iCode's built-in catalogue for a provider kind. Optionally filter with query."
    override val parameters = listOf(
        AssistantParameter("id", "A saved provider's id to query its server live", required = false),
        AssistantParameter("kind", "A provider kind to inspect iCode's built-in catalogue", AssistantParameterType.Choice(AssistantProviderKind.entries.map { it.name }), required = false),
        AssistantParameter("query", "Optional substring filter on model IDs", required = false),
    )
    override val kind = AssistantToolKind.Read

    override fun summary(arguments: JSONObject): String =
        arguments.textOrNull("id")?.let { id -> "List models from ${providers.list().firstOrNull { it.id == id }?.name ?: id}" }
            ?: arguments.textOrNull("kind")?.let { "List catalogue models for $it" }
            ?: "List available models"

    override suspend fun run(arguments: JSONObject): String {
        val query = arguments.textOrNull("query")
        val id = arguments.textOrNull("id")
        if (id != null) {
            val saved = providers.list().firstOrNull { it.id == id }
                ?: throw AssistantToolException("There is no model provider $id: ${SetupCall.ModelsList} lists them")
            val models = providers.fetchAvailable(saved.id, saved.kind, saved.baseUrl.orEmpty()).getOrElse {
                throw AssistantToolException(it.message ?: "The provider's models could not be listed")
            }
            val filtered = models.filter { query == null || it.id.contains(query, ignoreCase = true) }
            if (filtered.isEmpty()) return "${saved.name} returned no matching models."
            val shown = filtered.take(MAX_LISTED).joinToString("\n") { m ->
                "- ${m.id}" + AssistantRules.modelSummary(m).takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
            }
            val extra = if (filtered.size > MAX_LISTED) "\n… and ${filtered.size - MAX_LISTED} more (pass query to narrow)" else ""
            return "Models served by ${saved.name} (${filtered.size}):\n$shown$extra"
        }
        val kind = arguments.textOrNull("kind")?.let(::parseKind)
            ?: throw AssistantToolException("Give id (a saved provider) or kind (${AssistantProviderKind.entries.joinToString { it.name }})")
        val known = providers.catalogue()[kind].orEmpty().filter { query == null || it.id.contains(query, ignoreCase = true) }
        if (known.isEmpty()) return "No built-in catalogue models match for ${kind.label}."
        return "Known models for ${kind.label} (${known.size}):\n" + known.take(MAX_LISTED).joinToString("\n") { m ->
            "- ${m.id}" + AssistantRules.modelSummary(m).takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
        }
    }

    private companion object {
        const val MAX_LISTED = 60
    }
}

/** Adds or updates an LLM provider and optionally switches active chat/commit model, mode, or effort. */
internal class SaveAssistantProviderTool(private val providers: AssistantProviders) : AssistantTool {
    override val name = AssistantToolName.SaveAssistantProvider.id
    override val description = "Adds or changes an LLM/model provider or switches the active chat/commit model, mode, or effort — " +
        "exact same operations as Settings › Assistant › Providers. The user is asked first, every time. To add a provider, give kind, " +
        "models (array of model IDs or objects {id, context_window, max_output, images, reasoning}), and key / base_url where needed. " +
        "To update one, give id (from ${SetupCall.ModelsList}) and only what changes (or add_models / remove_models). Pass use_model " +
        "to switch the chat model, use_for_commits to set the commit-message model (or \"default\" to follow chat), mode, or effort."
    override val parameters = listOf(
        AssistantParameter("id", "A saved provider's id, to change or select from it; absent to add a new provider", required = false),
        AssistantParameter("kind", "Provider kind, when adding", AssistantParameterType.Choice(AssistantProviderKind.entries.map { it.name }), required = false),
        AssistantParameter("name", "Display name; kind label by default", required = false),
        AssistantParameter("base_url", "Server address for Ollama or OpenAICompatible", required = false),
        AssistantParameter("key", "API key, stored encrypted and never read back", required = false),
        AssistantParameter("models", "Full list of model IDs (or {id, context_window, max_output, images, reasoning} objects)", AssistantParameterType.Items(AssistantParameterType.Text), required = false),
        AssistantParameter("add_models", "Model IDs to append to an existing provider", AssistantParameterType.Items(AssistantParameterType.Text), required = false),
        AssistantParameter("remove_models", "Model IDs to remove from an existing provider", AssistantParameterType.Items(AssistantParameterType.Text), required = false),
        AssistantParameter("use_model", "Model ID on this provider to make the active chat model", required = false),
        AssistantParameter("use_for_commits", "Model ID on this provider for commit messages, or \"default\" to follow chat", required = false),
        AssistantParameter("mode", "Assistant mode", AssistantParameterType.Choice(AssistantMode.entries.map { it.name }), required = false),
        AssistantParameter("effort", "Reasoning effort, or \"Auto\"", AssistantParameterType.Choice(listOf("Auto") + AssistantEffort.entries.map { it.name }), required = false),
    )
    override val kind = AssistantToolKind.Change
    override val asksAlways = true

    override fun summary(arguments: JSONObject): String {
        val existing = existing(arguments)
        return when {
            existing != null && !mutatesProvider(arguments) -> "Update model settings for ${existing.name}"
            existing != null -> "Change the model provider ${existing.name}"
            arguments.textOrNull("kind") != null -> "Add the model provider ${arguments.textOrNull("name") ?: arguments.textOrNull("kind").orEmpty()}"
            else -> "Update assistant model settings"
        }
    }

    override fun detail(arguments: JSONObject): String {
        val existing = existing(arguments)
        val kindName = existing?.kind?.label ?: arguments.textOrNull("kind")
        val name = arguments.textOrNull("name") ?: existing?.name ?: kindName
        val header = when {
            existing != null && mutatesProvider(arguments) -> "Model provider: change “$name”"
            existing == null && arguments.textOrNull("kind") != null -> "Model provider: add “$name”"
            else -> "Assistant settings: update"
        }
        val fields = listOfNotNull(
            kindName?.let { "kind: $it" }, arguments.textOrNull("base_url")?.let { "url: $it" },
            "key: given (encrypted, never shown)".takeIf { arguments.textOrNull("key") != null },
            arguments.textOrNull("use_model")?.let { "chat model: $it" }, arguments.textOrNull("use_for_commits")?.let { "commit model: $it" },
            arguments.textOrNull("mode")?.let { "mode: $it" }, arguments.textOrNull("effort")?.let { "effort: $it" },
        ).joinToString(" · ").ifEmpty { null }
        return listOfNotNull(header, fields).joinToString("\n")
    }

    override suspend fun run(arguments: JSONObject): String {
        val id = arguments.textOrNull("id")
        val existing = id?.let { providers.list().firstOrNull { p -> p.id == it } ?: throw AssistantToolException("There is no model provider $it: ${SetupCall.ModelsList} lists them") }
        val notes = mutableListOf<String>()
        var targetId = existing?.id

        if (mutatesProvider(arguments) || (existing == null && arguments.textOrNull("kind") != null)) {
            val kind = existing?.kind ?: arguments.textOrNull("kind")?.let(::parseKind)
                ?: throw AssistantToolException("Give kind to add a provider: ${AssistantProviderKind.entries.joinToString { it.name }}")
            if (existing != null) {
                arguments.textOrNull("kind")?.takeIf { !it.equals(existing.kind.name, ignoreCase = true) }?.let {
                    throw AssistantToolException("${existing.name} is ${existing.kind.label}: remove it and add a provider of the other kind")
                }
            }
            val name = arguments.textOrNull("name") ?: existing?.name ?: kind.label
            val baseUrl = arguments.textOrNull("base_url") ?: existing?.baseUrl ?: kind.defaultBaseUrl.orEmpty()
            val models = mergeModels(existing?.models?.map { it.spec }.orEmpty(), arguments)
            val saved = providers.saveProvider(existing?.id.orEmpty(), kind, name, baseUrl, arguments.textOrNull("key"), models)
                .getOrElse { throw AssistantToolException(it.message ?: "Not saved") }
            targetId = saved.id
            notes += "${if (existing == null) "Added" else "Changed"} ${saved.name} (${saved.id}) with ${saved.models.size} model(s)" +
                if (saved.hasKey) ", key set" else ""
        }

        arguments.textOrNull("use_model")?.let { model ->
            val pid = targetId ?: providers.settings().choice?.provider
                ?: throw AssistantToolException("Give id of the provider that serves $model")
            providers.chooseModel(AssistantChoice(pid, model)).getOrElse { throw AssistantToolException(it.message ?: "Model not chosen") }
            notes += "active chat model set to $model"
        }
        arguments.textOrNull("use_for_commits")?.let { model ->
            val choice = if (model.equals("default", ignoreCase = true)) null else {
                val pid = targetId ?: providers.settings().choice?.provider
                    ?: throw AssistantToolException("Give id of the provider that serves $model")
                AssistantChoice(pid, model)
            }
            providers.chooseCommitModel(choice).getOrElse { throw AssistantToolException(it.message ?: "Commit model not chosen") }
            notes += if (choice == null) "commit model reset to follow chat model" else "commit model set to ${choice.model}"
        }
        arguments.textOrNull("mode")?.let { word ->
            val mode = AssistantMode.entries.firstOrNull { it.name.equals(word, ignoreCase = true) }
                ?: throw AssistantToolException("$word is not a mode: ${AssistantMode.entries.joinToString { it.name }}")
            providers.chooseMode(mode).getOrElse { throw AssistantToolException(it.message ?: "Mode not changed") }
            notes += "mode set to ${mode.name}"
        }
        arguments.textOrNull("effort")?.let { word ->
            val effort = if (word.equals("Auto", ignoreCase = true)) null else {
                AssistantEffort.entries.firstOrNull { it.name.equals(word, ignoreCase = true) }
                    ?: throw AssistantToolException("$word is not an effort: Auto, ${AssistantEffort.entries.joinToString { it.name }}")
            }
            providers.chooseEffort(effort).getOrElse { throw AssistantToolException(it.message ?: "Effort not changed") }
            notes += "effort set to ${effort?.name ?: "Auto"}"
        }
        if (notes.isEmpty()) throw AssistantToolException("Give fields to save a provider or switch model/mode/effort")
        return notes.joinToString("; ") + "."
    }

    private fun existing(arguments: JSONObject): AssistantProvider? =
        arguments.textOrNull("id")?.let { id -> providers.list().firstOrNull { it.id == id } }

    private fun mutatesProvider(arguments: JSONObject): Boolean =
        listOf("name", "base_url", "key", "models", "add_models", "remove_models").any { arguments.has(it) }

    private fun mergeModels(current: List<AssistantModelSpec>, arguments: JSONObject): List<AssistantModelSpec> {
        val base = (arguments.opt("models") as? JSONArray)?.let(::parseModelArray) ?: current
        val removed = (arguments.opt("remove_models") as? JSONArray)?.let(::parseStringSet).orEmpty()
        val added = (arguments.opt("add_models") as? JSONArray)?.let(::parseModelArray).orEmpty()
        val kept = base.filterNot { it.id in removed }
        val existingIds = kept.mapTo(HashSet()) { it.id }
        return kept + added.filterNot { it.id in existingIds }
    }

    private fun parseModelArray(array: JSONArray): List<AssistantModelSpec> = (0 until array.length()).mapNotNull { i ->
        when (val item = array.opt(i)) {
            is String -> item.trim().takeIf { it.isNotEmpty() }?.let(::AssistantModelSpec)
            is JSONObject -> item.textOrNull("id")?.let { id ->
                AssistantModelSpec(id, item.optLong("context_window").takeIf { it > 0 }, item.optLong("max_output").takeIf { it > 0 }, item.optBoolean("images"), item.optBoolean("reasoning"))
            }
            else -> null
        }
    }

    private fun parseStringSet(array: JSONArray): Set<String> =
        (0 until array.length()).mapNotNull { array.optString(it).trim().takeIf(String::isNotEmpty) }.toSet()
}

/** Removes a saved LLM provider and forgets its encrypted key; asked about every time. */
internal class RemoveAssistantProviderTool(private val providers: AssistantProviders) : AssistantTool {
    override val name = AssistantToolName.RemoveAssistantProvider.id
    override val description = "Removes a saved LLM/model provider by its id (from ${SetupCall.ModelsList}) and forgets its API key. " +
        "Chats are kept; if it served the active model, the choice moves to the first remaining model. The user is asked first, every time."
    override val parameters = listOf(AssistantParameter("id", "The provider's id"))
    override val kind = AssistantToolKind.Change
    override val asksAlways = true

    override fun summary(arguments: JSONObject): String = "Remove the model provider ${named(arguments)}"
    override fun detail(arguments: JSONObject): String = "Model provider: remove “${named(arguments)}” · its API key is forgotten; chats stay"

    override suspend fun run(arguments: JSONObject): String {
        val id = arguments.textOrNull("id") ?: throw AssistantToolException("Name the provider: its id, from ${SetupCall.ModelsList}")
        val removed = providers.removeProvider(id).getOrElse { throw AssistantToolException(it.message ?: "Not removed") }
        val next = providers.settings().choice
        return "Removed ${removed.name}." + (next?.let { " Active chat model is now ${it.model}." } ?: " No model provider remains configured.")
    }

    private fun named(arguments: JSONObject): String =
        arguments.textOrNull("id")?.let { id -> providers.list().firstOrNull { it.id == id }?.name ?: id }.orEmpty()
}

private fun parseKind(word: String): AssistantProviderKind =
    AssistantProviderKind.entries.firstOrNull { it.name.equals(word, ignoreCase = true) }
        ?: throw AssistantToolException("$word is not a provider kind: ${AssistantProviderKind.entries.joinToString { it.name }}")
