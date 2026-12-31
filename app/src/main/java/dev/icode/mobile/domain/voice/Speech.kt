package dev.icode.mobile.domain.voice

// Speech recognition and reading aloud with any provider (docs/voice-and-phone-control.md): what
// kinds of provider there are, a provider as the user set it up, and what a hearing or a speech
// session that failed says, the same for every one.

/** A kind of provider: what its form asks for, what it does with the audio, and how it reads aloud. */
enum class SpeechProviderKind(
    val label: String,
    /** Words come while the user speaks; else after they stop. */
    val live: Boolean,
    /** A request without a key is refused. */
    val needsKey: Boolean,
    /** The form asks for the server's address. */
    val asksAddress: Boolean,
    /** The models it suggests, the first its default; the user may type another. Empty: none to choose. */
    val models: List<String>,
    /** Where the audio goes, said on its page; null: this phone, or the address given. */
    val host: String?,
    /** How it reads aloud; null: it does not. */
    val speaking: SpeakingKind? = null,
    /** It hears the user; else it only reads aloud. */
    val hears: Boolean = true,
) {
    /** Android's own recognizer: on the phone where Android offers it, else the phone's recognition service. */
    Android(
        "Android", live = true, needsKey = false, asksAddress = false, models = emptyList(), host = null,
        speaking = SpeakingKind(host = null, voices = Voices.Android),
    ),

    /** On-device speech recognition and voices: sherpa-onnx, with Silero VAD and Smart Turn (#80). */
    Local(
        "On this phone", live = true, needsKey = false, asksAddress = false,
        models = emptyList(), host = null,
        speaking = SpeakingKind(
            host = null,
            voices = Voices.OfModel,
            models = LocalModelCatalog.ttsModels().map { it.id },
            speeds = SpeakingKind.SPEEDS,
        ),
    ),

    /** AssemblyAI's streaming speech-to-text (v3); its own examples stream with `universal-3-5-pro`. Its text-to-speech streams too, in the US or the EU. */
    AssemblyAI(
        "AssemblyAI", live = true, needsKey = true, asksAddress = false,
        models = listOf(
            "universal-3-5-pro", "universal-3-6-pro", "universal-3-6", "u3-rt-pro",
            "universal-streaming-multilingual", "universal-streaming-english", "whisper-rt",
        ),
        host = "streaming.assemblyai.com",
        speaking = SpeakingKind(
            host = "tts.us.assemblyai.com",
            voices = Voices.Fixed(SpeakingKind.ASSEMBLYAI_VOICES, own = true),
            regions = Regions.Fixed(listOf("United States" to "tts.us.assemblyai.com", "European Union" to "tts.eu.assemblyai.com")),
        ),
    ),

    /**
     * OpenAI's realtime transcription. `gpt-live-transcribe` is its realtime model; `gpt-realtime-whisper`
     * is left out: its sessions take no turn detection, and the hearing ends by it.
     */
    OpenAI(
        "OpenAI", live = true, needsKey = true, asksAddress = false, models = listOf("gpt-live-transcribe", "gpt-transcribe"), host = "api.openai.com",
        // Its Speech API shuts down on 2027-01-06; its spec sends new integrations to gpt-realtime-2.1-mini (docs/voice-and-phone-control.md).
        speaking = SpeakingKind(
            host = "api.openai.com",
            voices = Voices.Fixed(SpeakingKind.OPENAI_VOICES),
            models = listOf("gpt-realtime-2.1-mini", "gpt-realtime-2.1"),
            speeds = SpeakingKind.SPEEDS,
            // A chat model reads aloud.
            note = "Speaks, and may change a word",
        ),
    ),

    /** A server that speaks OpenAI's `/audio/transcriptions` and `/audio/speech`: on this phone, or one the user names. */
    OpenAICompatible(
        "Your own server", live = false, needsKey = false, asksAddress = true, models = emptyList(), host = null,
        speaking = SpeakingKind(host = null, voices = Voices.Typed("alloy"), speeds = SpeakingKind.SPEEDS),
    ),

    /** Deepgram's live speech-to-text. */
    Deepgram(
        "Deepgram", live = true, needsKey = true, asksAddress = false, models = listOf("nova-3", "nova-2"), host = "api.deepgram.com",
        speaking = SpeakingKind(host = "api.deepgram.com", voices = Voices.Fixed(SpeakingKind.DEEPGRAM_VOICES, suffixed = true), speeds = SpeakingKind.SPEEDS),
    ),

    /** Google Cloud Speech-to-Text v1, which takes an API key: v2 takes none; and its Text-to-Speech v1, which takes one too. */
    Google(
        "Google Cloud", live = false, needsKey = true, asksAddress = false, models = listOf("latest_short", "latest_long"), host = "speech.googleapis.com",
        speaking = SpeakingKind(host = "texttospeech.googleapis.com", voices = Voices.Listed, speeds = SpeakingKind.SPEEDS),
    ),

    /** Azure AI Speech's text-to-speech REST API, with a resource's key and region. It does not listen yet (docs/voice-and-phone-control.md). */
    Azure(
        "Azure AI Speech", live = false, needsKey = true, asksAddress = false, models = emptyList(), host = null, hears = false,
        speaking = SpeakingKind(host = "{region}.tts.speech.microsoft.com", voices = Voices.Listed, regions = Regions.Typed("eastus")),
    ),

    /** ElevenLabs' text-to-speech, its voices and models listed by its API; on its residency servers where the account is. It does not listen yet. */
    ElevenLabs(
        "ElevenLabs", live = false, needsKey = true, asksAddress = false, models = emptyList(), host = null, hears = false,
        speaking = SpeakingKind(
            host = "api.elevenlabs.io",
            voices = Voices.Listed,
            listsModels = true,
            regions = Regions.Fixed(
                listOf(
                    "Worldwide" to "api.elevenlabs.io",
                    "United States" to "api.us.elevenlabs.io",
                    "European Union" to "api.eu.residency.elevenlabs.io",
                    "India" to "api.in.residency.elevenlabs.io",
                    "Singapore" to "api.sg.residency.elevenlabs.io",
                ),
            ),
        ),
    ),
    ;

    /** It serves [way]. */
    fun serves(way: SpeechWay): Boolean = when (way) {
        SpeechWay.Listening -> hears
        SpeechWay.Speaking -> speaking != null
    }

    companion object {
        fun of(name: String?): SpeechProviderKind? = entries.firstOrNull { it.name == name }
    }
}

/**
 * A provider as the user set it up; its key is never here, only whether one is set. The language is no
 * provider's: it is one for all of voice ([VoiceState.language]).
 */
data class SpeechProvider(
    val id: String,
    val kind: SpeechProviderKind,
    val name: String,
    val address: String? = null,
    /** The model that listens; null: its kind's default. */
    val model: String? = null,
    val hasKey: Boolean = false,
    /** The assistant's OpenAI provider whose key this one uses, by its ID (OpenAI only): linked, never copied. */
    val keyFrom: String? = null,
    /** The voice that reads aloud; null: its kind's default. */
    val voice: String? = null,
    /** The model that reads aloud; null: its kind's default. */
    val voiceModel: String? = null,
    /** How fast it reads, 1 its voice's own pace; null: 1. */
    val speed: Float? = null,
    /** Where its servers are, as its kind's [Regions] name them; null: its kind's default. */
    val region: String? = null,
) {
    /** The model a hearing asks for; null on this phone, where it goes by the language ([LocalModelCatalog.hearingFor]). */
    val modelUsed: String? get() = model?.takeIf { it.isNotBlank() } ?: kind.models.firstOrNull()

    /** The model a speech session asks for; null on this phone, where it goes by what is downloaded ([LocalModelCatalog.voiceFor]). */
    val voiceModelUsed: String?
        get() = voiceModel?.takeIf { it.isNotBlank() } ?: kind.speaking?.models?.firstOrNull()?.takeIf { kind != SpeechProviderKind.Local }

    /** As it is saved: nothing typed is null, and what is typed loses the spaces around it. */
    fun tidy(): SpeechProvider = copy(
        name = name.trim(),
        address = address.typed(),
        model = model.typed(),
        voice = voice.typed(),
        voiceModel = voiceModel.typed(),
        speed = speed?.takeIf { it != 1f },
        region = region.typed(),
    )

    private fun String?.typed(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

    companion object {
        /** Android's recognizer: always there, and the one used until the user chooses another. */
        const val ANDROID = "android"

        val Android = SpeechProvider(ANDROID, SpeechProviderKind.Android, "Android")
    }
}

/** The two ways a provider serves: it hears the user, or it reads the answers aloud (docs/voice-and-phone-control.md). */
enum class SpeechWay { Listening, Speaking }

/** Why a hearing heard nothing, or a speech session said nothing, the same for every provider (docs/voice-and-phone-control.md). */
enum class SpeechFailure {
    NoKey,
    KeyRefused,
    NoCredit,
    Busy,
    Unreachable,
    Language,
    TooLong,
    Server,
    /** The microphone may not be used. */
    NotAllowed,
    Microphone,
    /** The phone has no recognizer, or no voice, of this kind. */
    Unavailable,
    /** An on-device model that is not downloaded yet. */
    NoModel,
    NothingHeard,
    /** Anything else: the provider's own words follow. */
    Failed,
    ;

    /** The provider's account needs the user, whichever way it served. */
    val ofAccount: Boolean get() = this == NoKey || this == KeyRefused || this == NoCredit
}

/** What went wrong with a provider when it last served [way], in [words] that say what to do. */
data class SpeechTrouble(val failure: SpeechFailure, val words: String, val way: SpeechWay) {
    /** It stands for [way] too. */
    fun concerns(way: SpeechWay): Boolean = failure.ofAccount || this.way == way
}
