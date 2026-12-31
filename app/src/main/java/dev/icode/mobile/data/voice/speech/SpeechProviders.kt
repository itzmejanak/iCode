package dev.icode.mobile.data.voice.speech

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.notices.VoiceNotices
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelRole
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.SpeechFailure
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.domain.voice.SpeechTrouble
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.phoneLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The speech providers' one owner (docs/voice-and-phone-control.md): the pages' intents and the agent's
 * tools call the same operations, one at a time, and what either changes shows at once. A refusal is
 * the user's notice, and the model's words.
 */
internal class SpeechProviders(
    private val store: SpeechProviderStore,
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
    /** The key of the assistant's OpenAI provider [id], decrypted for a hearing; null when it has none. */
    private val assistantKey: (id: String) -> String?,
) {
    private val lock = Any()

    fun start() {
        // One that could not be written is tried again at the next start.
        runCatching { store.oneLanguage(phoneLanguage()) }
        runCatching { store.oneHere() }
        publish()
    }

    /** Every provider, Android's first; none carries its key. */
    fun list(): List<SpeechProvider> = store.providers()

    /** The provider that listens, by its ID. */
    fun inUse(): String = store.inUse()

    /** The provider that speaks, by its ID. */
    fun speaker(): String = store.speaker()

    /** The language every provider hears and speaks, a BCP-47 tag; null: the phone's. */
    fun language(): String? = store.language()

    fun chooseLanguage(tag: String?): Result<Unit> = change {
        SpeechRules.languageProblem(tag)?.let { refuse(it.words) }
        store.chooseLanguage(tag)
        forget { it.failure == SpeechFailure.Language }
        // The services list the voices of one language.
        unlist { true }
    }

    /** The assistant's OpenAI providers with a key, which an OpenAI speech provider may take its key from: their IDs and names. */
    fun assistantKeys(): List<Pair<String, String>> = stateHolder.current.assistant.settings.providers
        .filter { it.kind == AssistantProviderKind.OpenAI && it.hasKey }.map { it.id to it.name }

    /** What went wrong with each provider last, while iCode runs. */
    fun failures(): Map<String, SpeechTrouble> = stateHolder.current.voice.failures

    /** Adds [provider] (ID "") or changes it; [key] null keeps the saved one. Android's has nothing to change. */
    fun save(provider: SpeechProvider, key: String?): Result<SpeechProvider> = change {
        val all = store.providers()
        val saved = all.firstOrNull { it.id == provider.id }
        if (provider.id.isNotEmpty() && saved == null) refuse("There is no speech provider ${provider.id}")
        // Android's keeps nothing; what it is given, the rules refuse in their words.
        val android = provider.id == SpeechProvider.ANDROID
        val next = if (android) SpeechProvider.Android.copy(voice = provider.voice, voiceModel = provider.voiceModel, speed = provider.speed) else provider
        val keySaved = saved?.hasKey == true && saved.kind == next.kind
        SpeechRules.problem(next, all, keyGiven = !key.isNullOrBlank(), keySaved = keySaved)?.let { refuse(it.words) }
        next.keyFrom?.takeIf { key.isNullOrBlank() }?.let { from ->
            if (assistantKeys().none { it.first == from }) refuse("The assistant has no OpenAI provider $from with a key")
        }
        // Its account changed: what was wrong with that one is no longer known.
        fun account(of: SpeechProvider?) = listOf(of?.keyFrom, of?.address, of?.region)
        if (!key.isNullOrBlank() || account(saved) != account(next)) {
            SpeechWay.entries.forEach { served(provider.id, it, null) }
            unlist { it == provider.id }
        }
        if (android) next else store.save(next, key)
    }

    fun remove(id: String): Result<SpeechProvider> = change {
        if (id == SpeechProvider.ANDROID) refuse("Android's recognizer and voice cannot be removed")
        val saved = find(id)
        val next = stateHolder.current.voice.listenerWithout(id, phoneLanguage())
        val listened = store.inUse() == id
        store.delete(id)
        // Nobody's voice goes to Android while this phone can hear it.
        if (listened && next.kind == SpeechProviderKind.Local) store.use(next.id, SpeechWay.Listening)
        saved
    }

    /** [id] serves [way] from now on. */
    fun use(id: String, way: SpeechWay): Result<SpeechProvider> = change {
        val provider = find(id)
        SpeechRules.wayProblem(provider, way)?.let(::refuse)
        store.use(id, way)
        provider
    }

    /** The recognizer on this phone hears with [model]; its provider is made where there is none. */
    fun hearWith(model: String): Result<SpeechProvider> = change {
        store.save((local() ?: SpeechProvider("", SpeechProviderKind.Local, SpeechProviderKind.Local.label)).copy(model = model), key = null)
    }.said()

    /** The recognizer on this phone listens from now on. */
    fun listenHere(): Result<Unit> = change { store.use(local()?.id ?: SpeechProvider.ANDROID, SpeechWay.Listening) }.said()

    /** [model] on this phone serves its way from now on, here or still to come; its provider is made where there is none. */
    fun useHere(model: LocalModelSpec): Result<Unit> = change {
        val here = local() ?: SpeechProvider("", SpeechProviderKind.Local, SpeechProviderKind.Local.label)
        when {
            model.role == LocalModelRole.Stt -> store.use(store.save(here.copy(model = model.id), key = null).id, SpeechWay.Listening)
            // Another model has voices of its own.
            else -> store.use(store.save(if (here.voiceModel == model.id) here else here.copy(voiceModel = model.id, voice = null), key = null).id, SpeechWay.Speaking)
        }
    }

    private fun local() = store.providers().firstOrNull { it.kind == SpeechProviderKind.Local }

    /** [id]'s provider — null: the one that serves [way] now — and its key, decrypted for a hearing or a speech session; or why it cannot serve. */
    fun connection(id: String?, way: SpeechWay): Result<Pair<SpeechProvider, String?>> = runCatching {
        val provider = find(id ?: stateHolder.current.voice.serving(way, phoneLanguage()).id)
        SpeechRules.wayProblem(provider, way)?.let(::refuse)
        val key = provider.keyFrom?.let(assistantKey) ?: store.key(provider.id)
        if (provider.kind.needsKey && key == null) refuse(SpeechRules.words(SpeechFailure.NoKey, provider))
        provider to key
    }

    /** [id] served [way]: with [trouble], or, null, well. Kept while iCode runs, for its row, its page and the agent. */
    fun served(id: String, way: SpeechWay, trouble: SpeechTrouble?) = stateHolder.update { snapshot ->
        val failures = snapshot.voice.failures
        val now = if (trouble != null) failures + (id to trouble) else if (failures[id]?.concerns(way) == true) failures - id else failures
        if (now == failures) snapshot else snapshot.copy(voice = snapshot.voice.copy(failures = now))
    }

    private fun forget(which: (SpeechTrouble) -> Boolean) =
        stateHolder.update { it.copy(voice = it.voice.copy(failures = it.voice.failures.filterValues { trouble -> !which(trouble) })) }

    /** What those providers listed is asked for again where it is shown. */
    private fun unlist(which: (String) -> Boolean) =
        stateHolder.update { it.copy(voice = it.voice.copy(choices = it.voice.choices.filterKeys { id -> !which(id) })) }

    /** The pages' operations; a test, a sample and a provider's choices are the voice coordinator's, which reaches the providers. */
    fun handle(intent: SpeechIntent) {
        when (intent) {
            is SpeechIntent.Edit -> stateHolder.update { it.copy(voice = it.voice.copy(editing = intent.provider, editingFor = intent.use)) }
            // Saved, its page shows it as kept: a new one now has its ID.
            is SpeechIntent.Save -> save(intent.provider, intent.key).said().onSuccess { kept ->
                stateHolder.update { it.copy(voice = it.voice.copy(editing = kept.takeIf { _ -> it.voice.editing?.id == intent.provider.id } ?: it.voice.editing)) }
            }
            is SpeechIntent.Remove -> remove(intent.id).said()
            is SpeechIntent.ChooseLanguage -> chooseLanguage(intent.tag).said()
            is SpeechIntent.Use -> use(intent.id, intent.way).said()
            is SpeechIntent.UseHere -> LocalModelCatalog.byId(intent.modelId)?.let { useHere(it).said() }
            is SpeechIntent.Test, is SpeechIntent.Hear, is SpeechIntent.Choices -> Unit
        }
    }

    private fun find(id: String): SpeechProvider = store.providers().firstOrNull { it.id == id } ?: refuse("There is no speech provider $id")

    private fun <T> change(block: () -> T): Result<T> = synchronized(lock) { runCatching(block).also { publish() } }

    /** The providers as they are now. Why the last hearing failed is no longer said: this may be what helped. */
    private fun publish() = stateHolder.update {
        it.copy(voice = it.voice.copy(heard = it.voice.heard?.takeIf { heard -> heard.problem == null }, language = store.language(), providers = store.providers(), inUse = store.inUse(), speaker = store.speaker(), listenerChosen = store.hasChosen(SpeechWay.Listening)))
    }

    private fun <T> Result<T>.said(): Result<T> = onFailure { failure ->
        scope.launch { stateHolder.tell(VoiceNotices.providerRefused(failure.message)) }
    }

    private fun refuse(words: String): Nothing = throw IllegalArgumentException(words)
}
