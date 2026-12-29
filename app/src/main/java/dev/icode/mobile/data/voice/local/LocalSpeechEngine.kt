package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.voice.live.LiveAudioFrame
import dev.icode.mobile.data.voice.speech.SpeechEngine
import dev.icode.mobile.data.voice.speech.SpeechEvent
import dev.icode.mobile.data.voice.speech.SpeechRequest
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.SpeechFailure
import dev.icode.mobile.domain.voice.TurnEndRules
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn

/**
 * Hears the user offline (#80) with the recognizer that knows their language, over the microphone every
 * live listener shares ([frames]). One hearing is a [LocalHearing].
 */
internal class LocalSpeechEngine(
    private val store: LocalModelStore,
    private val frames: (lead: Boolean) -> Flow<LiveAudioFrame>,
    private val backend: (LocalModelSpec, language: String) -> LocalAsrBackend,
    private val smartTurn: (FloatArray) -> Float?,
    private val phoneLanguage: () -> String = { Locale.getDefault().toLanguageTag() },
) : SpeechEngine {

    override fun hear(request: SpeechRequest, done: Deferred<Unit>): Flow<SpeechEvent> = channelFlow {
        val phone = phoneLanguage()
        val spec = LocalModelCatalog.sttFor(request.language, phone)
        if (spec == null) {
            send(SpeechEvent.Failed(SpeechFailure.Language))
            return@channelFlow
        }
        if (!store.isInstalled(spec)) {
            send(SpeechEvent.Failed(SpeechFailure.NoModel))
            return@channelFlow
        }
        val english = spec.id == LocalModelCatalog.PARAKEET_EN_STT
        val language = if (english) "en" else request.language?.takeIf(String::isNotBlank) ?: phone
        try {
            val words = LocalHearing(backend(spec, language), smartTurn, english) { send(SpeechEvent.Words(it, final = false)) }
                .run(frames(request.lead), done)
            send(SpeechEvent.Words(if (english && TurnEndRules.fillerOnly(words)) "" else words, final = true))
        } catch (stopped: CancellationException) {
            throw stopped
        } catch (_: IOException) {
            send(SpeechEvent.Failed(SpeechFailure.Microphone))
        } catch (failed: Exception) {
            send(SpeechEvent.Failed(SpeechFailure.Failed, failed.message))
        }
    }.flowOn(Dispatchers.Default)
}
