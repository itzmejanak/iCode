package dev.icode.mobile.domain.setup

import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.LocalSttKind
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
        val model = when {
            // Chosen, but its model was removed: it is brought again here, not on a page of settings.
            listener.kind == SpeechProviderKind.Local -> models.hearingModel(listener.model, listener.language, phone)
            // Nobody chose who listens, and nobody was asked.
            listener.id == SpeechProvider.ANDROID && setup.loaded && !snapshot.voice.listenerChosen && !setup.listeningAnswered -> SetupDefaults.listening(listener.language ?: phone)
            else -> null
        }?.takeUnless(models::ready) ?: return null
        return ListenAsk.Offer(model, models.missingMb(model), works = setup.known && listener.kind != SpeechProviderKind.Local)
    }

    /** The small recognizer beside a larger one that hears the same language; null where there is nothing to gain. */
    data class Smaller(val small: LocalModelSpec, val large: LocalModelSpec, val inUse: Boolean, val language: String?)

    fun smaller(snapshot: ICodeSnapshot, phone: String): Smaller? {
        val models = snapshot.voice.localModels
        val listener = snapshot.voice.chosen(SpeechWay.Listening).takeIf { it.kind == SpeechProviderKind.Local } ?: return null
        val heard = LocalModelCatalog.languageHeard(listener.language, phone)
        val small = SetupDefaults.listening(heard) ?: return null
        val used = models.hearingModel(listener.model, listener.language, phone) ?: return null
        val large = (if (used.id == small.id) LocalModelCatalog.knowing(heard).firstOrNull { it.id != small.id && it.id in models.installedIds } else used.takeIf(models::ready)) ?: return null
        return Smaller(small, large, inUse = used.id == small.id && models.ready(small), listener.language).takeIf { small.sizeMb < large.sizeMb && (it.inUse || used.id != small.id) }
    }

    /** A recognizer by what people know it as: "TinyASR", whichever its languages. */
    fun shortName(model: LocalModelSpec): String = if (model.sttKind == LocalSttKind.TinyAsr) "TinyASR" else model.name
}
