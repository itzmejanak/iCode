package dev.icode.mobile.domain.voice

import dev.icode.mobile.domain.SpeechIntent

/** What is typed on a cloud service's page over what is kept of it; null: not touched. A typed key is never in here, it stays in the page's memory. */
data class ServiceTyped(
    val address: String? = null,
    val region: String? = null,
    val model: String? = null,
    val voice: String? = null,
    val voiceModel: String? = null,
    val keyFrom: String? = null,
) {
    internal fun over(provider: SpeechProvider): SpeechProvider = provider.copy(
        address = address ?: provider.address,
        region = region ?: provider.region,
        model = model ?: provider.model,
        voice = voice ?: provider.voice,
        voiceModel = voiceModel ?: provider.voiceModel,
        keyFrom = keyFrom ?: provider.keyFrom,
    )
}

/** The models one of a service's ways can use, [chosen] among them; its API is still [asked] for them, or did not say ([missing]). */
data class ServiceModels(val chosen: VoiceOption, val options: List<VoiceOption>, val asked: Boolean = false, val missing: Boolean = false)

/**
 * A cloud service's account as its page shows it (docs/voice-and-phone-control.md; design/v2/settings/Voice Settings
 * Redesign.html): [kept] is what is saved, null for a [fresh] one that is to be added. What is chosen from a list
 * counts at once, as on the Voice page; only what is [typed], and a key ([keyTyped]), waits to be saved.
 */
class ServiceAccount(private val voice: VoiceState, private val kept: SpeechProvider?, fresh: SpeechProvider, typed: ServiceTyped, private val keyTyped: Boolean) {
    private val before = kept ?: fresh.copy(name = SpeechRules.freeName(fresh, voice.providers))
    private val problem: SpeechProblem?
    private val trouble: SpeechFailure? = voice.failures[before.id]?.failure?.takeIf { kept != null && it.ofAccount }

    /** The service, with what is typed. */
    val provider: SpeechProvider = typed.over(before)
    val kind: SpeechProviderKind = provider.kind

    init {
        problem = SpeechRules.problem(provider, voice.providers, keyGiven = keyTyped, keySaved = kept?.hasKey == true)
    }

    /** Something is typed that is not kept yet. */
    val changed: Boolean = keyTyped || provider.tidy() != before.tidy()
    val savable: Boolean = problem == null && (kept == null || changed)

    /** Its key does not do, so the page opens with the field for another. */
    val keyless: Boolean = trouble == SpeechFailure.KeyRefused || trouble == SpeechFailure.NoKey || (kept != null && kind.needsKey && !kept.hasKey && kept.keyFrom == null)

    /** What its page says under its name. */
    val words: String = when {
        kept == null -> if (kind.asksAddress) "Add its address" else "Add its account"
        !kind.hears -> "Speaks"
        kind.speaking == null -> "Listens"
        else -> "Listens and speaks"
    }

    /** What its account is in trouble for, where another key is not the way out. */
    val owes: String? = SpeechFailure.NoCredit.takeIf { it == trouble }?.let(SpeechRules::brief)

    /** Why what is typed into [field] will not do; null while it can still become right. */
    fun wrong(field: SpeechField): String? {
        val words = problem?.takeIf { it.field == field }?.words
        return when (field) {
            SpeechField.Key -> if (!keyless || keyTyped) null else if (trouble == SpeechFailure.KeyRefused) "${before.name} refused this key" else "${before.name} needs an API key"
            SpeechField.Address -> words.takeUnless { SpeechRules.addressBegun(provider.address.orEmpty()) }
            else -> words.takeUnless { provider.region.isNullOrBlank() }
        }
    }

    /** Where the user's voice or the answers go once it serves [way]: said before it is added. */
    fun goes(way: SpeechWay): String {
        val where = when {
            kind.asksAddress -> "your server"
            kind.speaking?.regions is Regions.Typed -> kind.label
            else -> SpeechRules.where(provider, way)
        }
        return "${if (way == SpeechWay.Listening) "Your voice goes" else "Your answers go"} to $where"
    }

    /** The models [way] can use; null where there is nothing to choose, or it is typed. */
    fun models(way: SpeechWay): ServiceModels? {
        val speaking = kind.speaking
        val fixed = if (way == SpeechWay.Listening) kind.models else speaking?.models.orEmpty()
        val used = if (way == SpeechWay.Listening) provider.modelUsed else provider.voiceModelUsed
        if (fixed.isNotEmpty()) {
            val options = (fixed + listOfNotNull(used)).distinct().map { VoiceOption(it, it) }
            return ServiceModels(options.first { it.id == used }, options)
        }
        if (way == SpeechWay.Listening || speaking?.listsModels != true) return null
        val listed = voice.choices[before.id]
        val options = listOf(VoiceOption("", "Default")) + listed?.models.orEmpty()
        val chosen = options.firstOrNull { it.id == used.orEmpty() } ?: VoiceOption(used.orEmpty(), used.orEmpty())
        return ServiceModels(chosen, if (chosen in options) options else options + chosen, asked = listed == null, missing = listed?.problem != null)
    }

    /** [model] serves [way] from now on; empty, or the first: the service's own choice. */
    fun use(way: SpeechWay, model: String): SpeechIntent {
        val fixed = if (way == SpeechWay.Listening) kind.models else kind.speaking?.models.orEmpty()
        val chosen = model.takeUnless { it.isEmpty() || it == fixed.firstOrNull() }
        return SpeechIntent.Save(if (way == SpeechWay.Listening) before.copy(model = chosen) else before.copy(voiceModel = chosen), key = null)
    }

    /** What removing it does: its key goes, and who does what it did. */
    fun removed(phone: String): String {
        val after = listOfNotNull(
            "${if (voice.listenerWithout(before.id, phone).kind == SpeechProviderKind.Android) "Android" else "this phone"} listens".takeIf { voice.inUse == before.id },
            "the phone's voice speaks".takeIf { voice.speaker == before.id },
        ).joinToString(" and ").replaceFirstChar { it.titlecase() }
        return listOf(if (kept?.hasKey == true) "Its key is forgotten." else "Its settings are forgotten.", if (after.isEmpty()) "" else "$after again.").joinToString(" ").trim()
    }
}
