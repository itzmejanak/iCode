package dev.icode.mobile.domain

import dev.icode.mobile.domain.voice.LiveVoiceTransport
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.SpokenReplies
import dev.icode.mobile.domain.voice.VoiceFrom

/** Voice in and out (docs/voice-and-phone-control.md): the microphone, the spoken answer, and when answers are read aloud. */
sealed interface VoiceIntent : ICodeIntent {
    /** Whether the microphone may be used, read again: Android's prompt answered, or iCode back in front. */
    data object Refresh : VoiceIntent

    /**
     * Listening requested from [from]. When [interrupt] is true (explicit user mic tap), active TTS
     * is hushed and awaited before opening the microphone; when false (automatic open/resume), the
     * request is ignored while speech output is active (#68).
     */
    data class Listen(val from: VoiceFrom, val interrupt: Boolean = true) : VoiceIntent

    /** Tapped again: the user is done talking, and what was heard is final. */
    data object FinishListening : VoiceIntent

    /** Listening stops, and nothing heard is kept. */
    data object CancelListening : VoiceIntent

    /** The spoken answer stops: a tap on the bubble, or Stop. */
    data object Silence : VoiceIntent

    /** The provider that reads aloud says a sample, so the user hears it before an answer. */
    data object Sample : VoiceIntent

    /** An answer in the chat read aloud on request, from its ▶: [key] names it while it is read. */
    data class Read(val key: String, val text: String) : VoiceIntent

    /** When answers are read aloud, as the user chose. */
    data class ChooseSpokenReplies(val spoken: SpokenReplies) : VoiceIntent
}

/** The speech providers (docs/voice-and-phone-control.md): the pages' operations, which the agent's tools share. */
sealed interface SpeechIntent : VoiceIntent {
    /** [provider]'s page opens: a new one has the ID "", and serves [use] once it is added. */
    data class Edit(val provider: SpeechProvider, val use: SpeechWay? = null) : SpeechIntent

    /** Adds [provider] (ID "") or changes it; [key] null keeps the one saved. */
    data class Save(val provider: SpeechProvider, val key: String?) : SpeechIntent

    data class Remove(val id: String) : SpeechIntent

    /** Every provider hears and speaks [tag] (BCP-47) from now on; null: the phone's language. */
    data class ChooseLanguage(val tag: String?) : SpeechIntent

    /** [id] serves [way] from now on. */
    data class Use(val id: String, val way: SpeechWay) : SpeechIntent

    /** [modelId] on this phone serves its way from now on, here or still to come: choosing brings nothing. */
    data class UseHere(val modelId: String) : SpeechIntent

    /** Listens once with [id], from its page: what is heard shows there, and is sent nowhere. */
    data class Test(val id: String) : SpeechIntent

    /** [id] says a sample, as saved, or in [voice], one of its own. */
    data class Hear(val id: String, val voice: String? = null) : SpeechIntent

    /** [id]'s voices, and its models where it lists them, asked of its API for its page. */
    data class Choices(val id: String) : SpeechIntent
}

/** First-class real-time voice conversation controls (Issue #67). */
sealed interface LiveVoiceIntent : VoiceIntent {
    /** Starts a continuous hands-free voice session from [from]; [transport] null auto-selects. */
    data class Start(val from: VoiceFrom, val transport: LiveVoiceTransport? = null) : LiveVoiceIntent

    /** Ends the active live voice session and releases microphone/speaker resources. */
    data object Stop : LiveVoiceIntent

    /** Mutes or unmutes the microphone while keeping the live session open. */
    data object ToggleMute : LiveVoiceIntent

    /** Explicitly interrupts active speech/thinking (manual barge-in) and returns to listening. */
    data object Interrupt : LiveVoiceIntent
}

/** On-device voice model store actions (#80). */
sealed interface LocalModelIntent : VoiceIntent {
    data class Download(val modelId: String) : LocalModelIntent

    /** [modelId] is not to come after all; what has come of it is kept for another time. */
    data class CancelDownload(val modelId: String) : LocalModelIntent
    data class Remove(val modelId: String) : LocalModelIntent
}
