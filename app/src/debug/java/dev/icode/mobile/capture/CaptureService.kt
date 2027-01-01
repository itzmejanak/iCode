package dev.icode.mobile.capture

import dev.icode.mobile.domain.AssistantProvider
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.voice.Heard
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalVoiceInventory
import dev.icode.mobile.domain.voice.SpeechFailure
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.domain.voice.SpeechTrouble
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceChoices
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceOption
import dev.icode.mobile.domain.voice.VoiceState

/** Every state of a cloud service's page (design/v2/settings/Voice Settings Redesign.html, "A cloud service"), by its name. */
internal object CaptureService {
    private val local = SpeechProvider("s-1", SpeechProviderKind.Local, SpeechProviderKind.Local.label)
    private val deepgram = SpeechProvider("s-2", SpeechProviderKind.Deepgram, "Deepgram", hasKey = true)
    private val eleven = SpeechProvider("s-3", SpeechProviderKind.ElevenLabs, "ElevenLabs", hasKey = true, voiceModel = "eleven_multilingual_v2")
    private val openAi = SpeechProvider("s-4", SpeechProviderKind.OpenAI, "OpenAI", keyFrom = "p-1")
    private val assembly = SpeechProvider("s-5", SpeechProviderKind.AssemblyAI, "AssemblyAI", hasKey = true)
    private val server = SpeechProvider(
        "s-6", SpeechProviderKind.OpenAICompatible, SpeechProviderKind.OpenAICompatible.label, hasKey = true,
        address = "https://speech.example.org/v1", model = "whisper-large-v3", voice = "af_heart", voiceModel = "kokoro",
    )
    private val models = listOf("eleven_multilingual_v2" to "Eleven Multilingual v2", "eleven_flash_v2_5" to "Eleven Flash v2.5", "eleven_v3" to "Eleven v3").map { VoiceOption(it.first, it.second) }

    private val here = LocalVoiceInventory(setOf(LocalModelCatalog.SMART_TURN_ID, LocalModelCatalog.ENGLISH_STT))

    private val states: Map<String, VoiceState> = mapOf(
        "service" to on(deepgram),
        "service-new" to new(SpeechProviderKind.Deepgram),
        "service-second" to on(deepgram).copy(editing = SpeechProvider("", SpeechProviderKind.Deepgram, "Deepgram"), editingFor = SpeechWay.Listening),
        "service-new-own" to new(SpeechProviderKind.OpenAICompatible),
        "service-new-own-voice" to new(SpeechProviderKind.OpenAICompatible, SpeechWay.Speaking),
        "service-new-openai" to new(SpeechProviderKind.OpenAI),
        "service-new-azure" to new(SpeechProviderKind.Azure, SpeechWay.Speaking),
        "service-new-eleven" to new(SpeechProviderKind.ElevenLabs, SpeechWay.Speaking),
        "service-refused" to on(deepgram).failing(deepgram, SpeechFailure.KeyRefused),
        "service-credit" to on(deepgram).failing(deepgram, SpeechFailure.NoCredit),
        "service-linked" to on(openAi),
        "service-servers" to on(eleven).copy(choices = mapOf(eleven.id to VoiceChoices(models = models))),
        "service-asking" to on(eleven),
        "service-missing" to on(eleven).copy(choices = mapOf(eleven.id to VoiceChoices(problem = "ElevenLabs did not answer"))),
        "service-assembly" to on(assembly),
        "service-own" to on(server),
        "service-nomic" to on(deepgram).copy(microphone = false),
        "service-listening" to on(deepgram).copy(heard = Heard(1, VoiceFrom.Test, "", final = false)),
        "service-heard" to on(deepgram).copy(heard = Heard(1, VoiceFrom.Test, "Open the settings and turn the brightness down a little", final = true)),
        "service-nothing" to on(deepgram).copy(heard = Heard(1, VoiceFrom.Test, "", final = true, problem = "Nothing was heard", wordless = true)),
        "service-deaf" to on(deepgram).failing(deepgram, SpeechFailure.Server).copy(heard = Heard(1, VoiceFrom.Test, "", final = true, problem = "Deepgram did not answer")),
    )

    fun snapshot(of: ICodeSnapshot, name: String): ICodeSnapshot? = states[name]?.let { voice ->
        val key = AssistantProvider(id = "p-1", kind = AssistantProviderKind.OpenAI, name = "OpenAI", baseUrl = null, hasKey = true, models = emptyList())
        of.copy(voice = voice, assistant = of.assistant.copy(settings = of.assistant.settings.copy(providers = listOf(key))))
    }

    private fun on(provider: SpeechProvider) = VoiceState(
        microphone = true, listenerChosen = true, providers = listOf(SpeechProvider.Android, local, provider),
        inUse = if (provider.kind.hears) provider.id else local.id, speaker = if (provider.kind.hears) SpeechProvider.ANDROID else provider.id,
        localModels = here, editing = provider,
    )

    private fun new(kind: SpeechProviderKind, use: SpeechWay = SpeechWay.Listening) = VoiceState(
        microphone = true, listenerChosen = true, providers = listOf(SpeechProvider.Android, local), inUse = local.id, localModels = here,
        editing = SpeechProvider("", kind, kind.label), editingFor = use,
    )

    private fun VoiceState.failing(provider: SpeechProvider, failure: SpeechFailure) =
        copy(failures = mapOf(provider.id to SpeechTrouble(failure, SpeechRules.words(failure, provider), SpeechWay.Listening)))
}
