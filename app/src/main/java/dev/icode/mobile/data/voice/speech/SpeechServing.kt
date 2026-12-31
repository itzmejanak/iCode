package dev.icode.mobile.data.voice.speech

import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceChoices
import dev.icode.mobile.domain.voice.VoiceRules
import dev.icode.mobile.domain.voice.phoneLanguage
import kotlinx.coroutines.CancellationException

/** Who hears and who speaks, ready to begin: the provider with its key, its engine, and what it is asked, in voice's one language. */
internal class SpeechServing(private val providers: SpeechProviders, private val engines: () -> SpeechEngines) {
    /** For a hearing with [id]; null: with the one that listens. */
    fun hearing(id: String?): Result<SpeechUse> = providers.connection(id, SpeechWay.Listening).map { (provider, key) ->
        SpeechUse(provider, engines().of(provider, key), SpeechRequest(providers.language(), provider.modelUsed))
    }

    /** For a speech session, of the one that speaks or a [sample]; in a [call], it plays as one. */
    fun voice(sample: VoiceSample?, call: Boolean): Result<VoiceUse> = providers.connection(sample?.provider, SpeechWay.Speaking).mapCatching { (provider, key) ->
        val language = providers.language()
        val voice = sample?.voice ?: VoiceRules.voiceUsed(provider, language ?: phoneLanguage())
        VoiceUse(provider, engines().voiceOf(provider, key, call), VoiceRequest(voice, provider.voiceModelUsed, language, provider.speed, communication = call))
    }

    /** What [id]'s API lists, or why it did not. */
    suspend fun choices(id: String): VoiceChoices = providers.connection(id, SpeechWay.Speaking).map { (provider, key) ->
        try {
            engines().choicesOf(provider, key, providers.language())
        } catch (stopped: CancellationException) {
            throw stopped
        } catch (failed: Exception) {
            VoiceChoices(problem = failed.trouble(provider, SpeechWay.Speaking).also { providers.served(provider.id, SpeechWay.Speaking, it) }.words)
        }
    }.getOrElse { VoiceChoices(problem = it.message) }
}
