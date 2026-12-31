package dev.icode.mobile.data.voice.live

import dev.icode.mobile.domain.Asked
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.voice.Heard
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.phoneLanguage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** A live conversation cannot go on; the message is for the user. */
internal class LiveFailed(message: String) : Exception(message)

/** The user's words in a live conversation (#67, #80), from whoever listens: in their turn, to a question, or over the assistant. */
internal class LiveHearing(
    private val snapshots: StateFlow<ICodeSnapshot>,
    private val listening: LiveListening,
    private val muted: StateFlow<Boolean>,
) {
    /** Words are being heard while the assistant works: what else is heard says nothing new. */
    @Volatile var busy = false
        private set

    /** The user's next words; null when it was muted, or a turn began. */
    suspend fun turn(events: LiveTransportEvents): String? = words(lead = false, events, over = { it.assistant.running }, cut = false)

    /** The words said to [question]; null when it no longer waits, is being read aloud, or it was muted. */
    suspend fun answer(question: Asked, events: LiveTransportEvents): String? = meanwhile {
        words(lead = true, events, over = { it.voice.ttsPlaybackActive || Asked.of(it)?.id != question.id }, cut = true)
    }

    /** The words of someone who spoke over the assistant, if there were any; with [shares], over the microphone that heard them. */
    suspend fun over(shares: Boolean, events: LiveTransportEvents): String? = meanwhile {
        // This phone's own recognizer ends by itself when no one speaks; the others are given only so long.
        val live = snapshots.value.voice.serving(SpeechWay.Listening, phoneLanguage()).kind.live
        hear(lead = true, patience = if (shares) null else if (live) WORDS_MILLIS else UPLOAD_MILLIS, events, shown = "")?.sent
    }

    private suspend fun <T> meanwhile(hear: suspend () -> T): T {
        busy = true
        return try {
            hear()
        } finally {
            busy = false
        }
    }

    /** Listens again until there are words, or until it is [over], which ends the hearing in hand only when it may [cut] it. */
    private suspend fun words(lead: Boolean, events: LiveTransportEvents, over: (ICodeSnapshot) -> Boolean, cut: Boolean): String? {
        var before = lead
        while (!muted.value && !over(snapshots.value)) {
            events.onUserTranscript("")
            // Words begun since the hearing before are heard from their start.
            val heard = hear(before, patience = null, events, over = over.takeIf { cut }) ?: return null
            heard.sent?.let { return it }
            if (!heard.wordless) throw LiveFailed(heard.problem ?: return null)
            delay(SILENCE_RETRY_MILLIS)
            before = true
        }
        return null
    }

    /**
     * One hearing, to its end; null when it was muted or [over], or no word came within [patience]. It says that it
     * listens once it does, or, with nothing [shown] yet, once there is a word.
     */
    private suspend fun hear(lead: Boolean, patience: Long?, events: LiveTransportEvents, shown: String? = null, over: ((ICodeSnapshot) -> Boolean)? = null): Heard? {
        val before = snapshots.value.voice.heard?.id
        var told = shown
        fun mine(state: ICodeSnapshot) = state.voice.heard?.takeIf { it.from == VoiceFrom.Live && it.id != before }
        listening.start(lead)
        if (patience != null) {
            withTimeoutOrNull(patience) { snapshots.first { state -> mine(state)?.let { it.final || it.text.isNotBlank() } == true } } ?: run {
                listening.stop()
                return null
            }
        }
        val ended = snapshots.first { state ->
            val heard = mine(state)
            if (heard != null && heard.problem == null && heard.text != told) {
                told = heard.text
                events.onUserTranscript(heard.text)
                events.onPhase(LiveVoicePhase.Listening)
            }
            muted.value || heard?.final == true || over?.invoke(state) == true
        }
        return mine(ended)?.takeIf { it.final } ?: run {
            if (!muted.value) listening.stop()
            null
        }
    }

    private companion object {
        const val SILENCE_RETRY_MILLIS = 300L

        /** How long a live recognizer has for its first word, and one that answers only once the user stops for all of them. */
        const val WORDS_MILLIS = 2_500L
        const val UPLOAD_MILLIS = 8_000L
    }
}
