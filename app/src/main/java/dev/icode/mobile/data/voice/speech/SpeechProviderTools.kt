package dev.icode.mobile.data.voice.speech

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.assistant.tools.textOrNull
import dev.icode.mobile.data.capabilities.BackendCapability
import dev.icode.mobile.data.capabilities.SetupCall
import dev.icode.mobile.data.capabilities.capability
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.SpokenReplies
import dev.icode.mobile.domain.voice.VoiceChoices
import dev.icode.mobile.domain.voice.VoiceRules
import dev.icode.mobile.domain.voice.Voices
import dev.icode.mobile.domain.voice.phoneLanguage
import org.json.JSONObject

// The agent's hold on the speech providers (docs/voice-and-phone-control.md): what the Speech
// Providers pages show and do, through SpeechProviders' own operations, for listening and for reading
// aloud. A key is given, never read back; every change is asked about, in every mode: a provider
// outlasts the chat, and decides where the user's voice and the answers go.

/** Shared backend capability for speech providers, voice choices, and spoken-replies settings. */
internal fun speechProviderCapability(
    providers: SpeechProviders,
    spokenReplies: (() -> SpokenReplies)? = null,
    setSpokenReplies: ((SpokenReplies) -> Unit)? = null,
    fetchChoices: (suspend (String) -> VoiceChoices)? = null,
): BackendCapability = capability(
    id = "speech_providers",
    label = "Speech and voice providers",
    userOnlyBoundaries = setOf("request_microphone_permission"),
) { _, _, _ -> speechProviderTools(providers, spokenReplies, setSpokenReplies, fetchChoices) }

/** The tools a chat has over [providers]. */
internal fun speechProviderTools(
    providers: SpeechProviders,
    spokenReplies: (() -> SpokenReplies)? = null,
    setSpokenReplies: ((SpokenReplies) -> Unit)? = null,
    fetchChoices: (suspend (String) -> VoiceChoices)? = null,
): List<AssistantTool> = listOf(
    ListSpeechProvidersTool(providers, spokenReplies, fetchChoices),
    SaveSpeechProviderTool(providers, setSpokenReplies),
    RemoveSpeechProviderTool(providers),
)

/** The speech providers, which one listens and which one speaks, and how each did: read-only. */
internal class ListSpeechProvidersTool(
    private val providers: SpeechProviders,
    private val spokenReplies: (() -> SpokenReplies)? = null,
    private val fetchChoices: (suspend (String) -> VoiceChoices)? = null,
) : AssistantTool {
    override val name = AssistantToolName.ListSpeechProviders.id
    override val description = "Lists the speech providers that hear the user's microphone, in the floating assistant and the chat, and that read the " +
        "answers aloud — Android's own and the ones the user added: each one's id, name, kind, model, whether its API key is " +
        "set (never the key), where its audio goes, how it reads aloud (voice, voice model, speed, where the text goes), its last " +
        "failure, and which one listens and which one speaks now; and the one language of them all. Pass choices_for with a provider id to fetch its live remote voices/models."
    override val parameters = listOf(
        AssistantParameter("choices_for", "Optional provider id to fetch live remote voices and voice models from its API", required = false),
    )
    override val kind = AssistantToolKind.Read

    override fun summary(arguments: JSONObject): String =
        arguments.textOrNull("choices_for")?.let { "List voices for speech provider $it" } ?: "List the speech providers"

    override suspend fun run(arguments: JSONObject): String {
        arguments.textOrNull("choices_for")?.let { id ->
            val fetch = fetchChoices ?: throw AssistantToolException("Fetching live voices is unavailable here")
            val listed = fetch(id)
            listed.problem?.let { throw AssistantToolException(it) }
            val voices = listed.voices.take(40).joinToString("\n") { "- ${it.id} (${it.label})" }.ifEmpty { "none listed" }
            val models = listed.models.take(20).joinToString(", ") { it.id }.ifEmpty { "default" }
            return "Voices for $id:\n$voices\nvoice models: $models"
        }
        val inUse = providers.inUse()
        val speaker = providers.speaker()
        val failures = providers.failures()
        val body = providers.list().joinToString("\n\n") { provider ->
            buildString {
                append(provider.id).append(" · ").append(provider.name).append(" · ").append(provider.kind.name)
                if (provider.id == inUse) append(" · listens now")
                if (provider.id == speaker) append(" · speaks now")
                val details = listOfNotNull(
                    provider.modelUsed?.let { "model: $it" },
                    provider.address?.let { "address: $it" },
                    when {
                        provider.keyFrom != null -> "key: the assistant's ${providers.assistantKeys().firstOrNull { it.first == provider.keyFrom }?.second ?: "provider"} (${provider.keyFrom})"
                        provider.kind.needsKey || provider.hasKey -> "key: ${if (provider.hasKey) "set" else "not set"}"
                        else -> null
                    },
                )
                if (details.isNotEmpty()) append("\n").append(details.joinToString(" · "))
                append("\n").append(if (provider.kind.hears) "audio: ${SpeechRules.where(provider)}" else "listens: no, it only reads aloud")
                append("\n").append(reading(provider, providers.language() ?: phoneLanguage()))
                failures[provider.id]?.let { append("\nlast failure: ").append(it.words) }
            }
        }
        val mode = spokenReplies?.invoke()?.let { "\nspoken_replies: ${it.name}" }.orEmpty()
        return "$body\n\nlanguage: ${providers.language() ?: PHONES}$mode"
    }
}

/** The language is the phone's: how the model says it, and is told it. */
private const val PHONE = "phone"
private const val PHONES = "the phone's"

/** What a provider does in [this] way, as the model is told it. */
private val SpeechWay.task: String
    get() = when (this) {
        SpeechWay.Listening -> "hears the microphone"
        SpeechWay.Speaking -> "reads the answers aloud"
    }

/** How [provider] reads aloud, as the agent is told it. */
private fun reading(provider: SpeechProvider, language: String): String {
    val speaking = provider.kind.speaking ?: return "reads aloud: no, it only listens"
    if (speaking.voices == Voices.Android) return "reads aloud: with the voice chosen in Android's settings"
    return "reads aloud: " + listOfNotNull(
        "voice: ${VoiceRules.voiceUsed(provider, language) ?: "its default"}",
        provider.voiceModelUsed?.let { "voice model: $it" },
        provider.speed?.let { "speed: ${VoiceRules.speedLabel(it)}" },
        "text to ${SpeechRules.where(provider, SpeechWay.Speaking)}",
    ).joinToString(" · ")
}

/** A provider added, or one changed, or what is one for all of them: the language, and when answers are read aloud; asked about each time. */
internal class SaveSpeechProviderTool(
    private val providers: SpeechProviders,
    private val setSpokenReplies: ((SpokenReplies) -> Unit)? = null,
) : AssistantTool {
    override val name = AssistantToolName.SaveSpeechProvider.id
    override val description = "Adds a speech provider or changes one, as the Speech Providers page does; the user is asked first, every " +
        "time. To add, give kind, then what it needs: key (an API key the user gave), address for a server of its own, region for Azure, " +
        "model. To read aloud: voice, voice_model, speed — only where its kind takes them. To change one, give its id " +
        "(${SetupCall.SpeechList}) and only what changes. language and spoken_replies are one for all of voice: give them alone to change nothing else. use: listening makes it the one that hears " +
        "the microphone, speaking the one that reads the answers aloud, both both. A key is saved and never shown again; an OpenAI " +
        "provider may instead use the key of the assistant's own OpenAI provider (key_from, its id in the assistant's providers). The " +
        "user can test it, and hear it, on its page."
    override val parameters = listOf(
        AssistantParameter("id", "A provider's id, to change it; absent to add", required = false),
        AssistantParameter("kind", "Its kind, to add one", AssistantParameterType.Choice(KINDS.map { it.name }), required = false),
        AssistantParameter("name", "Its name; its kind's by default", required = false),
        AssistantParameter("key", "Its API key, as the user gave it", required = false),
        AssistantParameter("key_from", "OpenAI only: the id of the assistant's OpenAI provider whose key it uses instead", required = false),
        AssistantParameter("address", "Its server's address, for a kind that asks one", required = false),
        AssistantParameter("model", "The model to ask for; its kind's default when absent", required = false),
        AssistantParameter("language", "The language the user speaks and is read to, whoever listens or speaks: a tag (en, en-GB), or phone for the phone's own", required = false),
        AssistantParameter("region", "Where its servers are: Azure's region (eastus), or AssemblyAI's or ElevenLabs' server host", required = false),
        AssistantParameter("voice", "The voice that reads aloud, by its provider's name for it; its kind's default when absent", required = false),
        AssistantParameter("voice_model", "The model that reads aloud, where its kind has one to choose", required = false),
        AssistantParameter("speed", "How fast it reads: 0.75, 1, 1.25 or 1.5, where its kind takes a speed", AssistantParameterType.Number, required = false),
        AssistantParameter("use", "What it does from now on: hears the microphone, reads the answers aloud, or both", AssistantParameterType.Choice(USES), required = false),
        AssistantParameter("spoken_replies", "When answers are read aloud: Off or InBubble", AssistantParameterType.Choice(SpokenReplies.entries.map { it.name }), required = false),
    )
    override val kind = AssistantToolKind.Change
    override val asksAlways = true

    override fun summary(arguments: JSONObject): String = when {
        ofAll(arguments) -> "Change the voice settings"
        else -> existing(arguments)?.let { "Change the speech provider ${it.name}" } ?: "Add the speech provider ${drafted(arguments)?.name ?: arguments.textOrNull("kind").orEmpty()}"
    }

    /** What the user is asked about: the key named, never shown. */
    override fun detail(arguments: JSONObject): String {
        val provider = runCatching { existing(arguments)?.let { changed(it, arguments) } ?: drafted(arguments) }.getOrNull()
        return listOfNotNull(
            "Speech: ${if (ofAll(arguments) || existing(arguments) != null) "change" else "add"}",
            provider?.let { "“${it.name}” · ${it.kind.label} · audio to ${SpeechRules.where(it)}" },
            listOfNotNull(
                "key: given".takeIf { arguments.textOrNull("key") != null },
                provider?.keyFrom?.let { from -> "key: the assistant's ${providers.assistantKeys().firstOrNull { it.first == from }?.second ?: from}" },
                provider?.modelUsed?.let { "model: $it" },
                provider?.region?.let { "region: $it" },
                provider?.voice?.let { "voice: $it" },
                provider?.voiceModel?.let { "voice model: $it" },
                provider?.speed?.let { "speed: ${VoiceRules.speedLabel(it)}" },
            ).joinToString(" · ").ifEmpty { null },
            arguments.textOrNull("language")?.let { "language: ${if (it == PHONE) PHONES else it}, for all of voice" },
            arguments.textOrNull("spoken_replies")?.let { "spoken replies: $it" },
            runCatching { uses(arguments) }.getOrDefault(emptyList()).joinToString("\n") { way -> "it ${way.task} from now on" }.ifEmpty { null },
        ).joinToString("\n")
    }

    override suspend fun run(arguments: JSONObject): String {
        val spokenArg = arguments.textOrNull("spoken_replies")
        val spokenMode = spokenArg?.let { word ->
            SpokenReplies.entries.firstOrNull { it.name.equals(word, ignoreCase = true) }
                ?: throw AssistantToolException("spoken_replies is ${SpokenReplies.entries.joinToString { it.name }}, not $word")
        }
        if (spokenMode != null && setSpokenReplies == null) throw AssistantToolException("Changing spoken_replies is unavailable here")
        val spoken = arguments.textOrNull("language")
        val language = spoken?.takeUnless { it == PHONE }
        SpeechRules.languageProblem(language)?.let { throw AssistantToolException(it.words) }
        val changeForAll = {
            if (spoken != null) providers.chooseLanguage(language).getOrElse { throw AssistantToolException(it.message ?: "Not saved") }
            spokenMode?.let { setSpokenReplies?.invoke(it) }
            listOfNotNull("language: ${language ?: PHONES}".takeIf { spoken != null }, spokenMode?.let { "spoken replies: ${it.label}" })
        }
        if (ofAll(arguments)) return "Changed for all of voice: ${changeForAll().joinToString("; ")}."
        val existing = arguments.textOrNull("id")?.let { id -> existing(arguments) ?: throw AssistantToolException("There is no speech provider $id: ${SetupCall.SpeechList} lists them") }
        val provider = existing?.let { changed(it, arguments) } ?: drafted(arguments) ?: throw AssistantToolException("Give kind, to add one: ${KINDS.joinToString { it.name }}")
        val ways = uses(arguments)
        // A way its kind does not serve is refused before anything is saved.
        ways.firstNotNullOfOrNull { SpeechRules.wayProblem(provider, it) }?.let { throw AssistantToolException(it) }
        val kept = providers.save(provider, arguments.textOrNull("key")).getOrElse { throw AssistantToolException(it.message ?: "Not saved") }
        ways.forEach { way -> providers.use(kept.id, way).getOrElse { throw AssistantToolException(it.message ?: "Not chosen") } }
        val forAll = changeForAll().joinToString("") { "; $it" }
        val all = providers.list()
        val serving = SpeechWay.entries.filter { kept.kind.serves(it) }.joinToString("") { way ->
            val chosen = all.firstOrNull { it.id == if (way == SpeechWay.Listening) providers.inUse() else providers.speaker() }
            if (chosen?.id == kept.id) "; it ${way.task}" else "; ${chosen?.name ?: "Android"} still ${way.task}"
        }
        return "${if (existing == null) "Added" else "Changed"} ${kept.name} (${kept.id})" + (if (kept.hasKey) ", key set" else "") + serving + forAll + "."
    }

    /** Only what is one for all of voice is given: no provider is added or changed. */
    private fun ofAll(arguments: JSONObject): Boolean =
        arguments.keys().asSequence().filter { !arguments.isNull(it) && arguments.get(it) != "" }.toSet().let { it.isNotEmpty() && FOR_ALL.containsAll(it) }

    /** The ways `use` chooses it for; `true`, as before, is listening. */
    private fun uses(arguments: JSONObject): List<SpeechWay> = when (val use = arguments.opt("use")) {
        null, false, "" -> emptyList()
        true, "listening" -> listOf(SpeechWay.Listening)
        "speaking" -> listOf(SpeechWay.Speaking)
        "both" -> SpeechWay.entries
        else -> throw AssistantToolException("use is ${USES.joinToString(", ")}, not $use")
    }

    private fun existing(arguments: JSONObject): SpeechProvider? = arguments.textOrNull("id")?.let { id -> providers.list().firstOrNull { it.id == id } }

    /** A new provider from the fields; null without a kind. */
    private fun drafted(arguments: JSONObject): SpeechProvider? {
        val kind = arguments.textOrNull("kind")?.let { name ->
            KINDS.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: throw AssistantToolException("$name is not a kind: ${KINDS.joinToString { it.name }}")
        } ?: return null
        return changed(SpeechProvider("", kind, kind.label), arguments).copy(name = arguments.textOrNull("name") ?: kind.label)
    }

    /** [provider] with what the fields change; its kind stays. */
    private fun changed(provider: SpeechProvider, arguments: JSONObject): SpeechProvider {
        arguments.textOrNull("kind")?.takeIf { existing(arguments) != null && !it.equals(provider.kind.name, ignoreCase = true) }?.let {
            throw AssistantToolException("${provider.name} is ${provider.kind.label}: remove it and add a provider of the other kind")
        }
        return provider.copy(
            name = arguments.textOrNull("name") ?: provider.name,
            address = arguments.textOrNull("address") ?: provider.address,
            model = arguments.textOrNull("model") ?: provider.model,
            keyFrom = arguments.textOrNull("key_from") ?: provider.keyFrom.takeIf { arguments.textOrNull("key") == null },
            region = arguments.textOrNull("region") ?: provider.region,
            voice = arguments.textOrNull("voice") ?: provider.voice,
            voiceModel = arguments.textOrNull("voice_model") ?: provider.voiceModel,
            speed = arguments.optDouble("speed").takeUnless { it.isNaN() }?.toFloat() ?: provider.speed,
        )
    }

    private companion object {
        /** The kinds the agent may add: Android's is always there. */
        val KINDS = SpeechProviderKind.entries.filter { it != SpeechProviderKind.Android }

        val USES = listOf("listening", "speaking", "both")

        val FOR_ALL = setOf("language", "spoken_replies")
    }
}

/** One of the user's providers forgotten, its key with it; asked about each time. */
internal class RemoveSpeechProviderTool(private val providers: SpeechProviders) : AssistantTool {
    override val name = AssistantToolName.RemoveSpeechProvider.id
    override val description = "Removes one of the user's speech providers, by its id (${SetupCall.SpeechList}): its key is forgotten. " +
        "If it heard the microphone, this phone's own recognizer does from now on where it is downloaded, else Android's; if it read the answers aloud, Android's voice does. The user " +
        "is asked first, every time. Android's cannot be removed."
    override val parameters = listOf(AssistantParameter("id", "The provider's id"))
    override val kind = AssistantToolKind.Change
    override val asksAlways = true

    override fun summary(arguments: JSONObject): String = "Remove the speech provider ${named(arguments)}"

    override fun detail(arguments: JSONObject): String = "Speech: remove “${named(arguments)}” · its key is forgotten"

    override suspend fun run(arguments: JSONObject): String {
        val id = arguments.textOrNull("id") ?: throw AssistantToolException("Name the provider: its id, from ${SetupCall.SpeechList}")
        val listened = providers.inUse() == id
        val spoke = providers.speaker() == id
        val removed = providers.remove(id).getOrElse { throw AssistantToolException(it.message ?: "Not removed") }
        return "Removed ${removed.name}." + (if (listened) " ${if (providers.inUse() == SpeechProvider.ANDROID) "Android's" else "This phone's own"} recognizer hears the microphone from now on." else "") +
            if (spoke) " Android's voice reads the answers aloud from now on." else ""
    }

    private fun named(arguments: JSONObject): String {
        val id = arguments.textOrNull("id").orEmpty()
        return providers.list().firstOrNull { it.id == id }?.name ?: id
    }
}
