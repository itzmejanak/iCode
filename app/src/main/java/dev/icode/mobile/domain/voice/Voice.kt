package dev.icode.mobile.domain.voice

// Voice in and out (docs/voice-and-phone-control.md), with Android's own speech recognition and text-to-speech:
// what the user chose, and what the screens show of it.

/** When the assistant's answers are read aloud. */
enum class SpokenReplies(val label: String, val description: String) {
    Off("Off", "Answers are only written"),
    InBubble("In the floating assistant", "Answers to what is asked in the floating assistant"),
    ;

    /**
     * Whether a turn's answer is spoken; [aloud] when its message was sent from the bubble. The chat
     * is read, not heard (owner's request, 2026-11-04): an answer there plays from its own ▶.
     */
    fun speaks(aloud: Boolean): Boolean = this == InBubble && aloud

    companion object {
        val DEFAULT = InBubble

        fun of(name: String?): SpokenReplies = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/** Where the microphone was tapped: the words heard go back there. Test: speech provider check; Live: continuous voice session. */
enum class VoiceFrom { Bubble, Chat, Test, Live }

/**
 * Words heard, as far as they have come; [final] once the user stopped talking, and then they are
 * sent. [problem] ends a hearing that heard nothing, said where the microphone was tapped: [wordless]
 * when it listened and no word came, and otherwise it failed. [id] tells one hearing from the next.
 */
data class Heard(val id: Long, val from: VoiceFrom, val text: String, val final: Boolean, val problem: String? = null, val wordless: Boolean = false) {
    /** What is sent: the words, once the user stopped talking. */
    val sent: String? get() = text.takeIf { final && problem == null && it.isNotBlank() }
}

/** Voice as the screens show it. */
data class VoiceState(
    /** When answers are read aloud: the user's one voice setting. */
    val spoken: SpokenReplies = SpokenReplies.DEFAULT,
    /** The microphone may be used: Android granted it. */
    val microphone: Boolean = false,
    /**
     * The microphone works while iCode is away: phone control's foreground service holds it, started
     * while iCode was on screen (docs/voice-and-phone-control.md).
     */
    val away: Boolean = false,
    val heard: Heard? = null,
    val speaking: Boolean = false,
    /** True from when a speech-output session starts until it ends or is hushed (covers startup and gaps between sentences, #68). */
    val ttsActive: Boolean = false,
    /** How often the user has cut the assistant short while it talked: with a tap, or by talking themselves. */
    val cutIns: Int = 0,
    /** The answer read on request ([dev.icode.mobile.domain.VoiceIntent.Read]), by its key, while it is read. */
    val reading: String? = null,
    /** The one language the user speaks and is read to, whoever listens or speaks: a BCP-47 tag (`en-US`); null: the phone's. */
    val language: String? = null,
    /** The speech providers (docs/voice-and-phone-control.md), Android's first. */
    val providers: List<SpeechProvider> = listOf(SpeechProvider.Android),
    /** The one that listens, by its ID. */
    val inUse: String = SpeechProvider.ANDROID,
    /** The user chose who listens; false: Android's does because nobody chose. */
    val listenerChosen: Boolean = false,
    /** The one that reads the answers aloud, by its ID (docs/voice-and-phone-control.md). */
    val speaker: String = SpeechProvider.ANDROID,
    /** The provider its page shows; a new one has the ID "". */
    val editing: SpeechProvider? = null,
    /** What a new one on its page is to do once it is added. */
    val editingFor: SpeechWay? = null,
    /** What went wrong with each provider last, while iCode runs. */
    val failures: Map<String, SpeechTrouble> = emptyMap(),
    /** What each provider's API listed for its page, by its ID, while iCode runs; absent while it is asked. */
    val choices: Map<String, VoiceChoices> = emptyMap(),
    /** Active real-time voice conversation session state (#67). */
    val live: LiveVoiceState = LiveVoiceState(),
    /** Downloaded on-device voice models and active local selections (#80). */
    val localModels: LocalVoiceInventory = LocalVoiceInventory(),
) {
    /** The language to hear and to speak, on a phone set to [phone]. */
    fun languageUsed(phone: String): String = language ?: phone

    /** The provider that serves [way], by its ID. */
    fun chosenId(way: SpeechWay): String = when (way) {
        SpeechWay.Listening -> inUse
        SpeechWay.Speaking -> speaker
    }

    /** Who listens on a phone set to [phone] once provider [id] is gone: this phone's own where its recognizer is here, else Android. */
    fun listenerWithout(id: String, phone: String): SpeechProvider {
        if (inUse != id) return chosen(SpeechWay.Listening)
        val here = providers.firstOrNull { it.kind == SpeechProviderKind.Local && it.id != id }
        return here?.takeIf { localModels.hearingModel(it.model, languageUsed(phone))?.let(localModels::ready) == true } ?: SpeechProvider.Android
    }

    /** The provider chosen for [way]. */
    fun chosen(way: SpeechWay): SpeechProvider = providers.firstOrNull { it.id == chosenId(way) } ?: SpeechProvider.Android

    /**
     * The provider that serves [way] on a phone set to [phone]: the one chosen, or Android's while this phone's own
     * cannot, having no recognizer for the language, or not the voice yet. A recognizer still to come is asked about
     * at the microphone ([dev.icode.mobile.domain.setup.ListenRules]): nobody's voice goes to Android unasked.
     */
    fun serving(way: SpeechWay, phone: String): SpeechProvider {
        val chosen = chosen(way)
        val able = chosen.kind != SpeechProviderKind.Local || when (way) {
            SpeechWay.Listening -> LocalModelCatalog.knowing(languageUsed(phone)).isNotEmpty()
            SpeechWay.Speaking -> localModels.ready(localModels.voiceModel(chosen.voiceModel))
        }
        return if (able) chosen else SpeechProvider.Android
    }

    /** True whenever local TTS session output is active, starting up, or pausing between sentences (#68, #80). */
    val ttsPlaybackActive: Boolean get() = speaking || ttsActive || reading != null

    /** True whenever any speech output is active — TTS session or OpenAI Realtime speaking (#68). */
    val playbackActive: Boolean get() = ttsPlaybackActive || live.phase == LiveVoicePhase.Speaking

    /** The microphone listens for [from]. */
    fun listening(from: VoiceFrom): Boolean = heard?.let { it.from == from && !it.final } == true
}
