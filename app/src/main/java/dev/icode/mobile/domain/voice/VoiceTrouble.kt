package dev.icode.mobile.domain.voice

import dev.icode.mobile.domain.BackgroundPlace

/** What helps when voice fails, as its button says it, and where in iCode that is. */
enum class VoiceHelp(val label: String, val place: BackgroundPlace?) {
    /** The service's account is wrong: its own page. */
    Account("Fix", BackgroundPlace.VoiceService),

    /** The key is the assistant's: OpenAI's live voice may use it. */
    Assistant("Fix", BackgroundPlace.AssistantProviders),

    /** Whoever was chosen cannot do it here: the Voice page has the others. */
    Voice("Fix", BackgroundPlace.Voice),

    /** Android gives the microphone only once iCode was on the screen. */
    Open("Open", BackgroundPlace.Assistant),

    /** It passes by itself. */
    Again("Again", null),
}

/**
 * Voice failed where it is used, not where it is set up (design/v2/settings/Voice Settings Redesign.html, "The same everywhere"):
 * [title] and [words] for a bar, [line] where there is room for one, and [help], the one thing that helps.
 */
data class VoiceTrouble(val title: String, val words: String, val help: VoiceHelp?, val provider: SpeechProvider? = null) {
    val line: String get() = if (help == VoiceHelp.Account) title else words.ifEmpty { title }

    companion object {
        /** Why the last hearing for [from] failed; null once it is put right, and when it only heard no word. */
        fun of(voice: VoiceState, phone: String, from: VoiceFrom): VoiceTrouble? {
            val heard = voice.heard?.takeIf { it.from == from && it.final && !it.wordless } ?: return null
            val problem = heard.problem ?: return null
            return of(voice, phone, SpeechWay.Listening, problem) ?: VoiceTrouble(NOT_HEARD, problem, VoiceHelp.Open.takeIf { problem == AWAY })
        }

        /** Why live voice ended; null while it goes on. */
        fun live(voice: VoiceState, phone: String): VoiceTrouble? {
            val error = voice.live.takeIf { it.phase == LiveVoicePhase.Error }?.error ?: return null
            SpeechWay.entries.firstNotNullOfOrNull { of(voice, phone, it, error) }?.let { return it }
            val assistants = SpeechFailure.entries.any { it.ofAccount && SpeechRules.words(it, ASSISTANTS) == error }
            return VoiceTrouble(error, "", if (assistants) VoiceHelp.Assistant else if (error == AWAY) VoiceHelp.Open else VoiceHelp.Again)
        }

        /** What stands behind [problem], when it is the failure of the one that serves [way]. */
        private fun of(voice: VoiceState, phone: String, way: SpeechWay, problem: String): VoiceTrouble? {
            val provider = voice.serving(way, phone)
            val known = voice.failures[provider.id]?.takeIf { it.words == problem }
                ?: SpeechTrouble(SpeechFailure.NoKey, problem, way).takeIf { problem == SpeechRules.words(it.failure, provider, way = way) }
                ?: return null
            val listens = way == SpeechWay.Listening
            if (known.failure.ofAccount) return VoiceTrouble(problem, if (listens) "It cannot listen now" else "It cannot speak now", VoiceHelp.Account, provider)
            val help = when (known.failure) {
                SpeechFailure.Language, SpeechFailure.Unavailable, SpeechFailure.NoModel -> VoiceHelp.Voice
                else -> VoiceHelp.Again
            }
            return VoiceTrouble(if (listens) NOT_HEARD else "It could not speak", SpeechRules.reason(known, provider), help, provider)
        }

        /** OpenAI with the assistant's key: no speech provider, so its account is the assistant's. */
        val ASSISTANTS = SpeechProvider("", SpeechProviderKind.OpenAI, SpeechProviderKind.OpenAI.label)

        /** Why the microphone is refused while iCode is away. */
        const val AWAY = "Open iCode once first"
        private const val NOT_HEARD = "It could not listen"
    }
}
