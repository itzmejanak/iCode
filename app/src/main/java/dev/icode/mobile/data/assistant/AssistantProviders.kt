package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AssistantAvailable
import dev.icode.mobile.domain.AssistantChoice
import dev.icode.mobile.domain.AssistantEffort
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.AssistantModel
import dev.icode.mobile.domain.AssistantModelSpec
import dev.icode.mobile.domain.AssistantProvider
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantSettings
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.notices.AssistantNotices
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The assistant's providers and model choices, owned once for both clients (Issue #62):
 * the UI's intents and the agent's tools call the same operations ([saveProvider], [removeProvider],
 * [chooseModel], [chooseCommitModel], [chooseMode], [chooseEffort], [fetchAvailable]), and what
 * either changes shows at once.
 */
internal class AssistantProviders(
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
    private val engine: AssistantEngine,
    private val store: AssistantProviderStore,
    private val page: AssistantPage,
    private val onProvidersChanged: (savedId: String?, removedId: String?) -> Unit = { _, _ -> },
) {
    private val lock = Any()

    /** A server being asked for its models by the UI: the newest asking replaces the one before. */
    @Volatile private var listing: Job? = null

    /** The settings as saved, each provider's models as the engine knows them. */
    fun settings(): AssistantSettings {
        val stored = store.settings()
        return AssistantSettings(
            providers = stored.providers.map { provider ->
                AssistantProvider(provider.id, provider.kind, provider.name, provider.baseUrl, provider.hasKey, provider.models.map { engine.model(provider.kind, it) })
            },
            choice = stored.choice,
            permission = stored.permission,
            effort = stored.effort,
            mode = stored.mode,
            commitChoice = stored.commitChoice,
        )
    }

    /** Every configured LLM provider; none carries its API key. */
    fun list(): List<AssistantProvider> = settings().providers

    /** Built-in model catalogue per provider kind. */
    fun catalogue(): Map<AssistantProviderKind, List<AssistantModel>> = engine.catalogue

    /** What the screens show of the settings, as saved now. */
    fun shown() {
        val settings = settings()
        page.state { it.copy(settings = settings) }
    }

    /** Adds a provider ([id] "") or replaces one; [key] null keeps a saved key of the same kind. */
    fun saveProvider(
        id: String,
        kind: AssistantProviderKind,
        name: String,
        baseUrl: String,
        key: String?,
        models: List<AssistantModelSpec>,
    ): Result<AssistantProvider> = synchronized(lock) {
        val current = settings().providers
        val saved = current.firstOrNull { it.id == id }
        if (id.isNotEmpty() && saved == null) return@synchronized failure("There is no model provider $id")
        val trimmedName = name.trim()
        val keySaved = saved?.hasKey == true && saved.kind == kind
        AssistantRules.providerProblem(kind, trimmedName, baseUrl, !key.isNullOrBlank(), keySaved, models)
            ?.let { return@synchronized failure(it) }
        val stored = runCatching {
            store.saveProvider(id, kind, trimmedName, AssistantRules.storedBaseUrl(kind, baseUrl), key, models)
        }.getOrElse { return@synchronized Result.failure(it) }
        shown()
        onProvidersChanged(stored, null)
        Result.success(settings().providers.first { it.id == stored })
    }

    /** Removes [id] and forgets its encrypted key; moves the chat choice to the first model left. */
    fun removeProvider(id: String): Result<AssistantProvider> = synchronized(lock) {
        val existing = settings().providers.firstOrNull { it.id == id }
            ?: return@synchronized failure("There is no model provider $id")
        runCatching { store.removeProvider(id) }.getOrElse { return@synchronized Result.failure(it) }
        shown()
        onProvidersChanged(null, id)
        Result.success(existing)
    }

    /** Selects [choice] as the active chat model after verifying the provider lists it. */
    fun chooseModel(choice: AssistantChoice): Result<AssistantChoice> = synchronized(lock) {
        requireListed(choice)?.let { return@synchronized failure(it) }
        runCatching { store.choose(choice) }.getOrElse { return@synchronized Result.failure(it) }
        shown()
        Result.success(choice)
    }

    /** Selects [choice] as the commit-message model, or null to follow the chat model. */
    fun chooseCommitModel(choice: AssistantChoice?): Result<AssistantChoice?> = synchronized(lock) {
        if (choice != null) requireListed(choice)?.let { return@synchronized failure(it) }
        runCatching { store.chooseCommitModel(choice) }.getOrElse { return@synchronized Result.failure(it) }
        shown()
        Result.success(choice)
    }

    fun chooseMode(mode: AssistantMode): Result<AssistantMode> = synchronized(lock) {
        runCatching { store.chooseMode(mode) }.getOrElse { return@synchronized Result.failure(it) }
        shown()
        Result.success(mode)
    }

    fun chooseEffort(effort: AssistantEffort?): Result<AssistantEffort?> = synchronized(lock) {
        runCatching { store.chooseEffort(effort) }.getOrElse { return@synchronized Result.failure(it) }
        shown()
        Result.success(effort)
    }

    /**
     * Queries a provider server for its live available models using [key] or the saved key of
     * [providerId] when [kind] matches. Shared by both the UI's Add Models / Test flow and tools.
     */
    suspend fun fetchAvailable(
        providerId: String,
        kind: AssistantProviderKind,
        baseUrl: String,
        key: String? = null,
    ): Result<List<AssistantModel>> {
        val saved = settings().providers.firstOrNull { it.id == providerId }
        val resolvedKey = key?.takeIf { it.isNotBlank() }
            ?: store.connection(providerId).takeIf { saved?.kind == kind }?.apiKey
        val problem = when {
            kind.asksBaseUrl && baseUrl.isBlank() -> "Enter the server's address"
            kind.needsKey && resolvedKey == null -> "Enter the API key to list its models"
            else -> null
        }
        if (problem != null) return failure(problem)
        val connection = AssistantConnection(kind, AssistantRules.storedBaseUrl(kind, baseUrl), resolvedKey)
        return try {
            Result.success(engine.available(connection))
        } catch (stopped: CancellationException) {
            throw stopped
        } catch (refused: AssistantTurnException) {
            failure(refused.message ?: "The provider refused the request")
        } catch (unexpected: Exception) {
            BackendLog.w(TAG, "Unable to list models (${unexpected.javaClass.simpleName})")
            failure("The provider's models could not be listed")
        }
    }

    // --- UI intent adapters over the same shared operations ---

    fun choose(choice: AssistantChoice) = remember { store.choose(choice) }

    /** Another provider's page, or a new one's: what was listed for the last one, or still is, is not its. */
    fun edit(intent: ICodeIntent.EditAssistantProvider) {
        listing?.cancel()
        page.state { it.copy(editing = intent.id, adding = intent.kind.takeIf { intent.id.isEmpty() }, available = null) }
    }

    suspend fun save(intent: ICodeIntent.SaveAssistantProvider) {
        saveProvider(intent.id, intent.kind, intent.name, intent.baseUrl, intent.key, intent.models)
            .onSuccess { saved ->
                // Its page has closed; another's may be open by now.
                page.state { if (it.editing == intent.id) it.copy(available = null) else it }
                stateHolder.tell(AssistantNotices.providerSaved(saved.name))
            }
            .onFailure { error ->
                if (error is IllegalArgumentException) stateHolder.tell(AssistantNotices.providerRefused(error.message.orEmpty()))
                else stateHolder.tell(AssistantNotices.providerNotSaved(intent.name.trim(), error.message))
            }
    }

    fun remove(id: String) = remember {
        removeProvider(id).getOrThrow()
        page.state { if (it.editing == id) it.copy(editing = "", available = null) else it }
    }

    /** Asks a server for its models and publishes the result to the provider page being edited. */
    fun list(intent: ICodeIntent.ListAssistantModels) {
        listing?.cancel()
        page.state { it.copy(available = AssistantAvailable(intent.provider)) }
        listing = scope.launch {
            val result = fetchAvailable(intent.provider, intent.kind, intent.baseUrl, intent.key)
            val available = result.fold(
                onSuccess = { models -> AssistantAvailable(intent.provider, loading = false, models = models) },
                onFailure = { error -> AssistantAvailable(intent.provider, loading = false, failure = error.message) },
            )
            // Only for the page still on that provider.
            page.state { if (it.editing == intent.provider) it.copy(available = available) else it }
        }
    }

    /** A choice kept, then shown; a failure said. */
    fun remember(change: () -> Unit) {
        runCatching(change).exceptionOrNull()?.let { failure ->
            scope.launch { stateHolder.tell(AssistantNotices.settingsNotSaved(failure.message)) }
            return
        }
        shown()
    }

    private fun requireListed(choice: AssistantChoice): String? {
        val provider = settings().providers.firstOrNull { it.id == choice.provider }
            ?: return "There is no model provider ${choice.provider}"
        if (provider.models.none { it.id == choice.model }) {
            return "${provider.name} does not list the model ${choice.model}"
        }
        return null
    }

    private fun <T> failure(words: String): Result<T> = Result.failure(IllegalArgumentException(words))

    private companion object {
        const val TAG = "AssistantProviders"
    }
}
