package dev.icode.mobile.domain.voice

import dev.icode.mobile.domain.SpeechIntent

/**
 * The voices of who speaks now, for its row and its sheet: [chosen] is the one in use, first where the others are
 * [asked] for, or did not come ([missing]). [own]: an account's own voices are taken by their name too.
 */
data class SpeakerVoices(
    val provider: SpeechProvider,
    val chosen: VoiceName,
    val voices: List<VoiceName>,
    val asked: Boolean = false,
    val missing: Boolean = false,
    val own: Boolean = false,
) {
    /** What the row says under the voice's name. */
    val words: String
        get() = when {
            asked -> "Asking for its voices…"
            missing -> "Its other voices are missing"
            chosen.words.isNotEmpty() -> chosen.words
            else -> "1 of ${voices.size} voices"
        }

    /** [id] reads from now on; empty: whichever the service takes by itself. */
    fun use(id: String) = SpeechIntent.Save(provider.copy(voice = id.ifBlank { null }), key = null)

    companion object {
        /** Null where there is nothing to choose: a single voice, one named on its page, Android's, or one not here yet. */
        fun of(voice: VoiceState, phone: String): SpeakerVoices? {
            val provider = speaker(voice, phone) ?: return null
            val kinds = provider.kind.speaking?.voices
            if (kinds == Voices.Listed) return listed(provider, voice.choices[provider.id])
            val language = voice.languageUsed(phone)
            val own = (kinds as? Voices.Fixed)?.own == true
            val names = VoiceRules.voices(provider, language).map { VoiceNames.of(provider.kind, it) }
            val used = VoiceRules.voiceUsed(provider, language) ?: return null
            if (names.size < 2 && !own) return null
            return SpeakerVoices(provider, names.firstOrNull { it.id == used } ?: VoiceName(used, used, "A voice of your own"), names, own = own)
        }

        /** The speeds who speaks now can read at; none where it takes no speed. */
        fun speeds(voice: VoiceState, phone: String): List<Float> = speaker(voice, phone)?.kind?.speaking?.speeds.orEmpty()

        /** Who speaks reads at [speed] from now on. */
        fun pace(voice: VoiceState, phone: String, speed: Float): SpeechIntent? = speaker(voice, phone)?.let { SpeechIntent.Save(it.copy(speed = speed), key = null) }

        /** Who was chosen to speak, once it can; this phone's with its model named, so that a voice of it can be kept. */
        private fun speaker(voice: VoiceState, phone: String): SpeechProvider? {
            val chosen = voice.chosen(SpeechWay.Speaking)
            if (voice.serving(SpeechWay.Speaking, phone).id != chosen.id) return null
            return if (chosen.kind == SpeechProviderKind.Local) chosen.copy(voiceModel = voice.localModels.voiceModel(chosen.voiceModel).id) else chosen
        }

        private fun listed(provider: SpeechProvider, choices: VoiceChoices?): SpeakerVoices {
            val names = listOf(VoiceName("", "Default", "The service's own choice")) + choices?.voices.orEmpty().map { VoiceName(it.id, it.label) }
            val chosen = names.firstOrNull { it.id == provider.voice.orEmpty() } ?: VoiceName(provider.voice.orEmpty(), "Your voice")
            return SpeakerVoices(provider, chosen, if (chosen in names) names else listOf(chosen) + names, asked = choices == null, missing = choices?.problem != null)
        }
    }
}
