package dev.icode.mobile.domain.voice

import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.LocalModelIntent
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.setup.SetupWords
import java.util.Locale

/** Who listens, or who speaks. */
sealed interface VoiceWho {
    /** This phone, with [model], here or still to come. */
    data class Here(val model: LocalModelSpec) : VoiceWho

    /** Android's own, or a cloud service. */
    data class Service(val provider: SpeechProvider) : VoiceWho
}

/** How who serves stands, and so what the user can do about it. */
sealed interface VoiceStanding {
    data object Ready : VoiceStanding

    /** Its model is still to be downloaded. */
    data object ToGet : VoiceStanding
    data class Coming(val fraction: Float?) : VoiceStanding
    data class Failed(val fraction: Float?) : VoiceStanding

    /** Its account needs the user. */
    data object Broken : VoiceStanding

    /** It works, and does not know the language. */
    data object Unfit : VoiceStanding
}

/** What a row, or an answer in a sheet, says of [who]. */
data class VoiceRow(val who: VoiceWho, val title: String, val words: String, val standing: VoiceStanding)

/** One answer to "Who listens" or "Who speaks": [spare], its model is here and not in use, so its room can be freed. */
data class VoiceAnswer(val row: VoiceRow, val chosen: Boolean, val spare: Boolean = false)

/**
 * The rows and sheets of voice (docs/voice-and-phone-control.md), one rule for Settings and the first start: who
 * listens and who speaks in the user's language, how each stands, and what a choice does. [phone] is the phone's
 * language (BCP-47); [wished], the recognizer a setup is bringing.
 */
class VoiceRows(private val voice: VoiceState, private val phone: String, private val wished: String? = null) {
    private val models = voice.localModels
    private val language = voice.languageUsed(phone)

    /** The language as the phone's user reads it. */
    private val read = languageName(language, Locale.forLanguageTag(phone))

    /** Who was chosen for [way], here or still to come; Android where this phone has no recognizer for the language. */
    fun who(way: SpeechWay): VoiceWho {
        val chosen = voice.chosen(way)
        val model = when {
            way == SpeechWay.Speaking -> models.voiceModel(chosen.voiceModel).takeIf { chosen.kind == SpeechProviderKind.Local }
            wish != null -> wish
            chosen.kind == SpeechProviderKind.Local -> models.shownModel(chosen.model, language) ?: return VoiceWho.Service(SpeechProvider.Android)
            else -> null
        }
        return model?.let(VoiceWho::Here) ?: VoiceWho.Service(chosen)
    }

    private val wish = wished?.let(LocalModelCatalog::byId)?.takeIf { it.knows(language) }

    /** The page's row for [way]. */
    fun row(way: SpeechWay): VoiceRow = when (val who = who(way)) {
        is VoiceWho.Here -> here(who, "On this phone") { "${who.model.label} · $it" }
        is VoiceWho.Service -> service(who, way)
    }

    /** Who can serve [way] on this phone, those that know the language first; then Android, which always can. */
    fun here(way: SpeechWay): List<VoiceAnswer> {
        val models = if (way == SpeechWay.Listening) LocalModelCatalog.knowing(language) else LocalModelCatalog.ttsModels().sortedByDescending { it.knows(language) }
        val answers = models.map { model ->
            val who = VoiceWho.Here(model)
            val row = here(who, model.label) { it }
            val here = this.models.ready(model)
            val size = ByteSize.fromMegabytes(if (here) model.sizeMb else this.models.missingMb(model))
            val words = when {
                row.standing is VoiceStanding.Coming || row.standing is VoiceStanding.Failed -> row.words
                way == SpeechWay.Listening -> if (here) "Ready · $size" else "$size · offline"
                else -> "${if (here) "Ready" else size} · ${voices(model)}"
            }
            // What it does not know stands in its words here: nothing is wrong with one that is not in use.
            answer(row.copy(words = words, standing = row.standing.takeUnless { it == VoiceStanding.Unfit } ?: VoiceStanding.Ready), way).let { it.copy(spare = here && !it.chosen) }
        }
        val android = answer(service(VoiceWho.Service(SpeechProvider.Android), way, asked = true), way)
        return if (way == SpeechWay.Listening) answers + android else listOf(android) + answers
    }

    /** The user's cloud services that can serve [way]. */
    fun services(way: SpeechWay): List<VoiceAnswer> =
        voice.providers.filter { it.kind.serves(way) && it.kind != SpeechProviderKind.Android && it.kind != SpeechProviderKind.Local }
            .map { answer(service(VoiceWho.Service(it), way), way) }

    /** Recognizers that are here for languages the user does not speak now: their room can be freed too. */
    fun others(): List<LocalModelSpec> = LocalModelCatalog.sttModels().filter { it.id in models.installedIds && !it.knows(language) }

    /** What the bar adds while who was chosen is not here yet: who does it until then. */
    val until: String?
        get() {
            val listener = who(SpeechWay.Listening)
            val speaker = who(SpeechWay.Speaking)
            return when {
                listener is VoiceWho.Here && !models.ready(listener.model) -> "${name(trying)} listens until it is here"
                speaker is VoiceWho.Here && !models.ready(speaker.model) -> "The phone's voice until it is here"
                else -> null
            }
        }

    /** Who hears the user on this page now, where nothing is asked first: Android, until the recognizer is here. */
    val trying: SpeechProvider
        get() = voice.serving(SpeechWay.Listening, phone).let { serves ->
            val able = serves.kind != SpeechProviderKind.Local || models.hearingModel(serves.model, language)?.let(models::ready) == true
            if (able) serves else SpeechProvider.Android
        }

    /** What choosing [who] for [way] does; nothing where they serve already. What was coming for the one before is not needed now. */
    fun choose(way: SpeechWay, who: VoiceWho): List<ICodeIntent> {
        val before = who(way)
        if (who == before) return emptyList()
        val use = if (who is VoiceWho.Here) SpeechIntent.UseHere(who.model.id) else SpeechIntent.Use((who as VoiceWho.Service).provider.id, way)
        return listOfNotNull(use, (before as? VoiceWho.Here)?.model?.let(::stop))
    }

    /** What choosing the language of [tag] does; null: the phone's. A recognizer that was to come and does not know it is not needed; this phone still is to listen. */
    fun speak(tag: String?): List<ICodeIntent> {
        val lost = wished?.let(LocalModelCatalog::byId)?.takeUnless { it.knows(tag ?: phone) }
        val here = voice.providers.firstOrNull { it.kind == SpeechProviderKind.Local }
        return listOfNotNull(SpeechIntent.ChooseLanguage(tag), if (lost != null && here != null) SpeechIntent.Use(here.id, SpeechWay.Listening) else null, lost?.let { LocalModelIntent.CancelDownload(it.id) })
    }

    /** Downloads [model], or goes on where it stopped; a recognizer also after a restart, and it is asked about at the microphone. */
    fun bring(model: LocalModelSpec): ICodeIntent = if (model.role == LocalModelRole.Stt) SetupIntent.ListenHere(model.id) else LocalModelIntent.Download(model.id)

    /** What hearing the language [code] on this phone takes: nothing more, its size, or Android; null where a cloud service or Android listens anyway. */
    fun takes(code: String): String? {
        if (wish == null && voice.chosen(SpeechWay.Listening).kind != SpeechProviderKind.Local) return null
        val model = models.hearingModel(null, code) ?: return "Android"
        return if (models.ready(model)) READY else ByteSize.fromMegabytes(models.missingMb(model))
    }

    private fun stop(model: LocalModelSpec) = LocalModelIntent.CancelDownload(model.id).takeIf { models.standing(model) is ModelStanding.Coming }

    private fun here(who: VoiceWho.Here, title: String, named: (String) -> String): VoiceRow {
        val model = who.model
        return when (val standing = models.standing(model)) {
            ModelStanding.Here -> if (model.knows(language)) VoiceRow(who, title, named("offline"), VoiceStanding.Ready) else VoiceRow(who, title, named("speaks no $read"), VoiceStanding.Unfit)
            is ModelStanding.ToGet -> VoiceRow(who, title, named(ByteSize.fromMegabytes(standing.mb)), VoiceStanding.ToGet)
            is ModelStanding.Coming -> VoiceRow(who, title, named(standing.words), VoiceStanding.Coming(standing.fraction))
            is ModelStanding.Failed -> VoiceRow(who, title, SetupWords.failure(standing.reason), VoiceStanding.Failed(standing.fraction))
        }
    }

    /** [asked]: said to someone who is choosing, and not why Android serves. */
    private fun service(who: VoiceWho.Service, way: SpeechWay, asked: Boolean = false): VoiceRow {
        val provider = who.provider
        val android = provider.kind == SpeechProviderKind.Android
        val title = if (!android) provider.name else if (way == SpeechWay.Listening) "Android" else "Phone's voice"
        val trouble = voice.failures[provider.id]?.takeIf { it.concerns(way) }?.failure
            ?: SpeechFailure.NoKey.takeIf { provider.kind.needsKey && !provider.hasKey && provider.keyFrom == null }
        trouble?.let(SpeechRules::brief)?.let { return VoiceRow(who, title, it, VoiceStanding.Broken) }
        val dumb = way == SpeechWay.Speaking && (provider.kind.speaking?.voices as? Voices.Fixed)?.suffixed == true && VoiceRules.voices(provider, language).isEmpty()
        if (dumb) return VoiceRow(who, title, "Speaks no $read", VoiceStanding.Unfit)
        val words = when {
            !android -> SpeechRules.where(provider, way)
            way == SpeechWay.Speaking -> "Ready, no download"
            !asked && LocalModelCatalog.knowing(language).isEmpty() -> "$read is not on the phone yet"
            else -> "May send your voice to Google"
        }
        return VoiceRow(who, title, words, VoiceStanding.Ready)
    }

    private fun answer(row: VoiceRow, way: SpeechWay) = VoiceAnswer(row, chosen = row.who == who(way))

    private fun name(provider: SpeechProvider) = when (provider.kind) {
        SpeechProviderKind.Android -> "Android"
        SpeechProviderKind.Local -> models.hearingModel(provider.model, language)?.label ?: provider.name
        else -> provider.name
    }

    /** "11 voices", or which languages alone it speaks when the user's is not one of them. */
    private fun voices(model: LocalModelSpec): String = when {
        !model.knows(language) -> "${model.known(phone)} only"
        model.speakers.size > 1 -> "${model.speakers.size} voices"
        else -> "1 voice"
    }

    companion object {
        const val READY = "Ready"
    }
}

/** Voice as it would be with [who] serving [way]: the first start shows a choice before anything changes. */
fun VoiceState.with(way: SpeechWay, who: VoiceWho): VoiceState {
    val provider = when (who) {
        is VoiceWho.Service -> who.provider
        is VoiceWho.Here -> (providers.firstOrNull { it.kind == SpeechProviderKind.Local } ?: SpeechProvider("here", SpeechProviderKind.Local, SpeechProviderKind.Local.label))
            .let { if (way == SpeechWay.Listening) it.copy(model = who.model.id) else it.copy(voiceModel = who.model.id) }
    }
    val known = if (providers.any { it.id == provider.id }) providers.map { if (it.id == provider.id) provider else it } else providers + provider
    return if (way == SpeechWay.Listening) copy(providers = known, inUse = provider.id) else copy(providers = known, speaker = provider.id)
}
