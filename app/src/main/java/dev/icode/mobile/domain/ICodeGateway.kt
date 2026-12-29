package dev.icode.mobile.domain

import kotlinx.coroutines.flow.Flow
import dev.icode.mobile.domain.voice.LiveTranscript
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Stable UI boundary for the later runtime/storage/Git implementation.
 *
 * Production adapters will implement this interface. Compose never shells out or reads files directly.
 */
interface ICodeGateway {
    val snapshot: StateFlow<ICodeSnapshot>
    val effects: Flow<ICodeEffect>
        get() = emptyFlow()

    /** The language servers' completions, asked from the editor's completion thread (docs/editor-and-language-services.md). */
    val languageCompletions: LanguageCompletions
        get() = LanguageCompletions.None

    /** The language servers' semantic tokens, asked by the editor (docs/editor-and-language-services.md). */
    val languageHighlights: LanguageHighlights
        get() = LanguageHighlights.None

    /** Live microphone sound level (`0f..1f`) while listening; `0f` at rest. */
    val voiceLevel: StateFlow<Float>
        get() = ZERO_VOICE_LEVEL

    /** Live streaming delta of the active assistant turn, kept off [snapshot] to avoid per-token UI storms. */
    val assistantLive: StateFlow<AssistantLiveState>
        get() = EMPTY_ASSISTANT_LIVE

    /** A live conversation's words as they come, kept off [snapshot] for the same reason. */
    val liveTranscript: StateFlow<LiveTranscript>
        get() = EMPTY_TRANSCRIPT

    fun dispatch(intent: ICodeIntent)
}

private val ZERO_VOICE_LEVEL: StateFlow<Float> = MutableStateFlow(0f)
private val EMPTY_ASSISTANT_LIVE: StateFlow<AssistantLiveState> = MutableStateFlow(AssistantLiveState())
private val EMPTY_TRANSCRIPT: StateFlow<LiveTranscript> = MutableStateFlow(LiveTranscript())
