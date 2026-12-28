package dev.icode.mobile.data.voice.speech

import android.content.Context
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.VoiceChoices
import dev.icode.mobile.domain.voice.VoiceRules
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.CoroutineScope

/**
 * The engines for a provider (docs/voice-and-phone-control.md): one branch per kind for
 * each way. A new provider is a kind, an adapter — or one already here that speaks its protocol — and
 * its branch; nothing else changes.
 */
internal class SpeechEngines(
    context: Context,
    scope: CoroutineScope,
    private val onLevel: (Float) -> Unit = {},
    private val audio: SpeechAudio = SpeechMicrophone(onLevel),
    private val onOutputLevel: (Float) -> Unit = {},
    private val onOutputCreated: (VoiceOutput) -> Unit = {},
    private val localSpeech: (() -> SpeechEngine)? = null,
    private val localVoice: ((() -> VoiceOutput) -> VoiceEngine)? = null,
) {
    private val android by lazy { AndroidSpeech(context.applicationContext, onLevel) }
    private val androidVoice by lazy { AndroidVoice(context.applicationContext, scope) }

    /** One client for every provider's sockets and requests, made when one is first used. */
    internal val http: HttpClient by lazy {
        HttpClient(OkHttp) {
            install(WebSockets)
            // Set per request, for the uploads: a socket waits on the user, and has no timeout of its own.
            install(HttpTimeout)
        }
    }

    /** [provider]'s engine; [key] is its key, decrypted for this hearing alone. */
    fun of(provider: SpeechProvider, key: String?): SpeechEngine = when (provider.kind) {
        SpeechProviderKind.Android -> android
        SpeechProviderKind.Local -> localSpeech?.invoke() ?: throw IllegalArgumentException("On-device speech engine is unavailable")
        SpeechProviderKind.AssemblyAI -> AssemblyAiSpeech(requireNotNull(key), audio, http)
        SpeechProviderKind.OpenAI -> OpenAiSpeech(requireNotNull(key), audio, http)
        SpeechProviderKind.OpenAICompatible -> UploadSpeech(audio, OpenAiTranscription(http, requireNotNull(provider.address), key))
        SpeechProviderKind.Deepgram -> DeepgramSpeech(requireNotNull(key), audio, http)
        SpeechProviderKind.Google -> UploadSpeech(audio, GoogleRecognition(http, requireNotNull(key)))
        SpeechProviderKind.Azure, SpeechProviderKind.ElevenLabs -> throw IllegalArgumentException("${provider.name} cannot listen yet")
    }

    /** [provider]'s voice; [key] is its key, decrypted for this speech session alone. */
    fun voiceOf(provider: SpeechProvider, key: String?, communication: Boolean = false): VoiceEngine {
        val player = { VoicePlayer(communication = communication, onLevel = onOutputLevel).also(onOutputCreated) }
        return when (provider.kind) {
            SpeechProviderKind.Android -> androidVoice
            SpeechProviderKind.Google -> SentenceVoice(GoogleVoice(http, requireNotNull(key)), player)
            SpeechProviderKind.ElevenLabs -> SentenceVoice(ElevenLabsVoice(http, requireNotNull(key), base(provider)), player)
            SpeechProviderKind.Azure -> SentenceVoice(AzureVoice(http, requireNotNull(key), base(provider)), player)
            SpeechProviderKind.OpenAICompatible -> SentenceVoice(CompatibleVoice(http, requireNotNull(provider.address), key), player)
            SpeechProviderKind.AssemblyAI -> assemblyAiVoice(http, requireNotNull(key), VoiceRules.host(provider), player)
            SpeechProviderKind.Deepgram -> deepgramVoice(http, requireNotNull(key), player)
            SpeechProviderKind.OpenAI -> openAiVoice(http, requireNotNull(key), player)
            SpeechProviderKind.Local -> localVoice?.invoke(player) ?: throw IllegalArgumentException("On-device voice engine is unavailable")
        }
    }

    /** What [provider]'s API lists for its page: its voices, and its models where it lists them. */
    suspend fun choicesOf(provider: SpeechProvider, key: String?): VoiceChoices = when (provider.kind) {
        SpeechProviderKind.Google -> GoogleVoice.choices(http, requireNotNull(key), provider.language)
        SpeechProviderKind.ElevenLabs -> ElevenLabsVoice.choices(http, requireNotNull(key), base(provider))
        SpeechProviderKind.Azure -> AzureVoice.choices(http, requireNotNull(key), provider.language, base(provider))
        else -> VoiceChoices()
    }

    private fun base(provider: SpeechProvider) = "https://" + VoiceRules.host(provider)
}
