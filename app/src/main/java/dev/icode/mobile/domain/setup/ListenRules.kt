package dev.icode.mobile.domain.setup

import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechWay

/** What a tap on the microphone asks first (docs/first-start-and-setup.md). */
sealed interface ListenAsk {
    val model: LocalModelSpec

    /** [mb] still to download. [works]: Android has listened until now, and does so until this is answered. */
    data class Offer(override val model: LocalModelSpec, val mb: Int, val works: Boolean) : ListenAsk {
        val size: String get() = ByteSize.fromMegabytes(mb)
    }

    /** It was wanted and is on its way, or failed: then [state] says it. */
    data class Wait(override val model: LocalModelSpec, val state: PartState) : ListenAsk
}

object ListenRules {
    /** What to ask before listening, on a phone set to [phone] (a BCP-47 tag); null: just listen. */
    fun ask(snapshot: ICodeSnapshot, phone: String): ListenAsk? {
        val setup = snapshot.setup
        val models = snapshot.voice.localModels
        setup.wishes.listening?.let(LocalModelCatalog::byId)?.let { return ListenAsk.Wait(it, Readiness.of(snapshot).listening) }
        val listener = snapshot.voice.chosen(SpeechWay.Listening)
        val language = snapshot.voice.languageUsed(phone)
        val model = when {
            // Chosen, but its model was removed: it is brought again here, not on a page of settings.
            listener.kind == SpeechProviderKind.Local -> models.hearingModel(listener.model, language)
            // Nobody chose who listens, and nobody was asked.
            listener.id == SpeechProvider.ANDROID && setup.loaded && !snapshot.voice.listenerChosen && !setup.listeningAnswered -> SetupDefaults.listening(language)
            else -> null
        }?.takeUnless(models::ready) ?: return null
        return ListenAsk.Offer(model, models.missingMb(model), works = setup.known && listener.kind != SpeechProviderKind.Local)
    }
}
