package dev.icode.mobile.capture

import dev.icode.mobile.domain.AssistantChoice
import dev.icode.mobile.domain.AssistantModel
import dev.icode.mobile.domain.AssistantProvider
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.AssistantSettings
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.setup.SetupPage
import dev.icode.mobile.domain.voice.Heard
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceState
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelDownloadState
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
import dev.icode.mobile.domain.voice.VoiceTrouble

/** Every state design/v2/settings/Voice Settings Redesign.html draws, by its name (`--es capture_case <name>`). */
internal object CaptureVoice {
    private val tiny = LocalModelCatalog.ENGLISH_STT
    private const val KOKORO = LocalModelCatalog.KOKORO_EN_TTS
    private val german = LocalModelCatalog.knowing("de").first().id
    private val names = listOf("Rachel", "Adam", "Bella", "Charlotte", "Daniel", "Emily", "George", "Jessica", "Liam", "Matilda", "River", "Sarah", "Will")
    private val all = setOf(LocalModelCatalog.SMART_TURN_ID, tiny, LocalModelCatalog.PARAKEET_EN_STT, KOKORO)

    private val local = SpeechProvider("s-1", SpeechProviderKind.Local, SpeechProviderKind.Local.label)
    private val kokoro = local.copy(voiceModel = KOKORO)
    private val deepgram = SpeechProvider("s-2", SpeechProviderKind.Deepgram, "Deepgram", hasKey = true)
    private val eleven = SpeechProvider("s-3", SpeechProviderKind.ElevenLabs, "ElevenLabs", voice = "v-1", hasKey = true)

    private val ready = voice(local, here = setOf(LocalModelCatalog.SMART_TURN_ID, tiny))

    /** An assistant that is set up: only its voice fails. */
    private val answers = AssistantSettings(
        listOf(AssistantProvider("p-1", AssistantProviderKind.DeepSeek, "DeepSeek", baseUrl = null, hasKey = true, models = listOf(AssistantModel("deepseek-chat")))),
        AssistantChoice("p-1", "deepseek-chat"),
    )

    private val states: Map<String, VoiceState> = mapOf(
        "ready" to ready,
        "skipped" to VoiceState(microphone = true),
        "chosen" to ready.copy(language = "de"),
        "coming" to ready.copy(language = "de").loading(LocalModelDownloadState(german, 0.45f, totalMb = 31)),
        "waiting" to ready.copy(language = "de").loading(
            LocalModelDownloadState(LocalModelCatalog.PIPER_TTS, 0.3f, totalMb = 26), LocalModelDownloadState(german, waiting = true, status = "After Piper"),
        ),
        "failed" to ready.copy(language = "de").loading(LocalModelDownloadState(german, 0.62f, error = "timeout", totalMb = 31)),
        "unknown" to ready.copy(language = "ne"),
        "region" to ready.copy(language = "en-GB"),
        "nomic" to ready.copy(microphone = false),
        "live" to ready.copy(live = LiveVoiceState(LiveVoicePhase.Listening)),
        "listening" to ready.heard("", final = false),
        "heard" to ready.heard("Good morning, iCode"),
        "heardlong" to ready.heard("Open the settings and turn the brightness down a little"),
        "nothing" to ready.heard("", problem = SpeechRules.words(SpeechFailure.NothingHeard, SpeechProvider.Android), wordless = true),
        "deaf" to voice(deepgram).failing(deepgram, SpeechFailure.Server).heard("", problem = SpeechRules.words(SpeechFailure.Server, deepgram)),
        "refused" to voice(deepgram).failing(deepgram, SpeechFailure.KeyRefused),
        "chat-refused" to unheard(SpeechFailure.KeyRefused),
        "chat-unreachable" to unheard(SpeechFailure.Unreachable),
        "chat-language" to unheard(SpeechFailure.Language),
        "away" to ready.heard("", problem = VoiceTrouble.AWAY),
        "live-refused" to unheard(SpeechFailure.KeyRefused).ended(SpeechFailure.KeyRefused),
        "live-unreachable" to unheard(SpeechFailure.Unreachable).ended(SpeechFailure.Unreachable),
        "voicechosen" to voice(kokoro, kokoro, setOf(LocalModelCatalog.SMART_TURN_ID, tiny)),
        "voicefailed" to voice(kokoro, kokoro, setOf(LocalModelCatalog.SMART_TURN_ID, tiny)).loading(LocalModelDownloadState(KOKORO, 0.38f, error = "timeout", totalMb = 104)),
        "voice" to voice(kokoro, kokoro, all),
        "playing" to voice(kokoro, kokoro, all).copy(speaking = true),
        "unfit" to voice(kokoro, kokoro, all).copy(language = "de"),
        "cloud" to voice(kokoro, kokoro, all).let { it.copy(providers = it.providers + deepgram) },
        "asking" to voice(local, eleven, all),
        "missing" to voice(local, eleven, all).copy(choices = mapOf(eleven.id to VoiceChoices(problem = "ElevenLabs did not answer"))),
        "badkey" to voice(local, eleven, all).failing(eleven, SpeechFailure.KeyRefused).copy(choices = mapOf(eleven.id to VoiceChoices(problem = "ElevenLabs refused the key"))),
        "many" to voice(local, eleven, all).copy(choices = mapOf(eleven.id to VoiceChoices(voices = names.mapIndexed { at, name -> VoiceOption("v-$at", name) }))),
    )

    /** The snapshot of [name]; "first-…" is the first start's voice page in that state. Null: no such state. */
    fun snapshot(of: ICodeSnapshot, name: String): ICodeSnapshot? {
        val voice = states[name.removePrefix(FIRST)] ?: return null
        if (!name.startsWith(FIRST)) return of.copy(voice = voice, assistant = of.assistant.copy(settings = answers, opened = true))
        return of.copy(voice = voice, setup = of.setup.copy(loaded = true, answered = setOf(SetupPage.Assistant)))
    }

    /** The microphone of the chat and of the floating panel, after [failure]. */
    private fun unheard(failure: SpeechFailure) = voice(deepgram).failing(deepgram, failure).copy(language = "en", editing = deepgram)
        .copy(heard = Heard(1, VoiceFrom.Chat, "", final = true, problem = SpeechRules.words(failure, deepgram)))

    private fun VoiceState.ended(failure: SpeechFailure) = copy(live = LiveVoiceState(LiveVoicePhase.Error, from = VoiceFrom.Chat, error = SpeechRules.words(failure, deepgram)))

    private fun voice(listener: SpeechProvider, speaker: SpeechProvider = SpeechProvider.Android, here: Set<String> = emptySet()) = VoiceState(
        microphone = true, listenerChosen = true,
        providers = listOf(SpeechProvider.Android, listener, speaker).distinctBy { it.id }, inUse = listener.id, speaker = speaker.id,
        localModels = LocalVoiceInventory(here),
    )

    private fun VoiceState.loading(vararg downloads: LocalModelDownloadState) = copy(localModels = localModels.copy(downloads = downloads.toList()))

    private fun VoiceState.failing(provider: SpeechProvider, failure: SpeechFailure) =
        copy(failures = mapOf(provider.id to SpeechTrouble(failure, SpeechRules.words(failure, provider), SpeechWay.Listening)))

    private fun VoiceState.heard(text: String, final: Boolean = true, problem: String? = null, wordless: Boolean = false) =
        copy(heard = Heard(1, VoiceFrom.Test, text, final, problem, wordless))

    private const val FIRST = "first-"
}
