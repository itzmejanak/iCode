package dev.icode.mobile.data.voice.live

import dev.icode.mobile.data.voice.speech.VoiceOutput
import dev.icode.mobile.data.voice.speech.WholeSamples
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.SpokenOver
import java.util.Base64
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * Who speaks when in one [OpenAiRealtimeSession]. The server says that something was heard, and iCode
 * what it means: over the assistant a sound only pauses it, and the words heard — or none — decide
 * whether it stops ([SpokenOver]).
 */
internal class RealtimeConversation(
    private val output: VoiceOutput,
    private val muted: () -> Boolean,
    private val events: LiveTransportEvents,
    private val send: suspend (JSONObject) -> Unit,
) {
    private sealed interface Playback {
        class Audio(val pcm: ByteArray) : Playback
        class Over(val answer: Int) : Playback
    }

    private val lock = Mutex()
    private val playback = Channel<Playback>(Channel.UNLIMITED)
    private var samples = WholeSamples()

    /** An answer is being written, and one sounds. */
    private var answering = false
    private var speaking = false

    /** Which answer is the current one: a stopped one's end is no news. */
    private var answer = 0

    /** Why the voice waits: what was heard over it, by the item it will be; or another app, which has the sound. */
    private var over: String? = null
    private var paused = false

    /** The user's words wait for the answer they stopped to be over: one is written at a time. */
    private var answerNext = false

    /** What is heard now, and what the current answer answers. */
    private var userText = ""
    private var question = ""
    private var assistantText = ""

    /** Plays what comes until cancelled. */
    suspend fun play() {
        for (item in playback) {
            when (item) {
                is Playback.Audio -> output.play(item.pcm, OpenAiRealtimeSession.RATE)
                is Playback.Over -> {
                    output.drain()
                    lock.withLock { if (item.answer == answer) heardOut() }
                }
            }
        }
    }

    /** It stops talking: because the user tapped, or as its sound is gone. */
    suspend fun interrupt(byUser: Boolean) = lock.withLock {
        answerNext = false
        stopTalking(byUser)
        rest()
    }

    suspend fun pause(on: Boolean) = lock.withLock {
        paused = on
        output.hold(paused || over != null)
    }

    suspend fun mute(on: Boolean) = lock.withLock {
        // Words cut off by it never end: the voice waits for them no longer.
        if (on) goOn() else send(event("input_audio_buffer.clear"))
        events.onVoice(false)
        rest()
    }

    suspend fun received(message: JSONObject) = lock.withLock {
        when (message.optString("type")) {
            "input_audio_buffer.speech_started" -> {
                userText = ""
                events.onUserTranscript("")
                events.onVoice(true)
                if (speaking || answering) {
                    over = message.optString("item_id")
                    output.hold(true)
                } else {
                    rest()
                }
            }
            "input_audio_buffer.committed" -> if (message.optString("item_id") != over) {
                answer()
                events.onVoice(false)
            }
            "conversation.item.input_audio_transcription.delta" -> {
                userText += message.optString("delta")
                events.onUserTranscript(userText)
            }
            "conversation.item.input_audio_transcription.completed" -> {
                userText = message.optString("transcript").ifBlank { userText }.trim()
                events.onUserTranscript(userText)
                val asked = assistantText.trimEnd().endsWith('?')
                if (message.optString("item_id") == over) spokenOver(SpokenOver.of(userText, asked)) else question = userText
            }
            // Heard, only not written down: the model has the sound itself, and answers that.
            "conversation.item.input_audio_transcription.failed" ->
                if (message.optString("item_id") == over) spokenOver(SpokenOver.Words)
            "response.created" -> {
                answering = true
                assistantText = ""
                events.onAssistantTranscript("")
                rest()
            }
            "response.output_audio.delta" -> sound(message.optString("delta"))
            "response.output_audio_transcript.delta" -> {
                assistantText += message.optString("delta")
                events.onAssistantTranscript(assistantText)
            }
            "response.output_audio_transcript.done" -> {
                assistantText = message.optString("transcript").ifBlank { assistantText }.trim()
                events.onAssistantTranscript(assistantText)
            }
            "response.done" -> answered(message.optJSONObject("response"))
            "error" -> {
                val problem = message.optJSONObject("error")?.optString("message")?.ifBlank { null }
                // Stopped as it ended by itself: there was nothing left to stop.
                if (problem != null && !problem.contains("no active response", ignoreCase = true)) events.onError(problem)
            }
        }
    }

    fun close() {
        playback.close()
        output.close()
    }

    private suspend fun spokenOver(meant: SpokenOver) {
        when (meant) {
            SpokenOver.Nothing -> {
                send(event("conversation.item.delete").put("item_id", over))
                events.onUserTranscript(question)
                goOn()
            }
            SpokenOver.Quiet, SpokenOver.Stop -> stopTalking(byUser = true)
            SpokenOver.Words -> {
                answerNext = answering
                stopTalking(byUser = true)
                question = userText
                if (!answerNext) return answer()
            }
        }
        rest()
    }

    private suspend fun answer() {
        send(event("response.create"))
        events.onPhase(LiveVoicePhase.Thinking)
    }

    private suspend fun stopTalking(byUser: Boolean) {
        while (playback.tryReceive().isSuccess) { /* what it had left to say goes */ }
        output.flush()
        samples = WholeSamples()
        if (speaking || answering) {
            exchanged()
            if (byUser) events.onCutIn()
        }
        answer++
        speaking = false
        if (answering) send(event("response.cancel"))
        goOn()
    }

    private fun goOn() {
        over = null
        output.hold(paused)
        events.onVoice(false)
    }

    private fun sound(encoded: String) {
        // Of an answer that was stopped, some may still be on its way.
        if (encoded.isEmpty() || !answering || answerNext) return
        val pcm = samples.of(Base64.getDecoder().decode(encoded)).takeIf { it.isNotEmpty() } ?: return
        speaking = true
        playback.trySend(Playback.Audio(pcm))
        rest()
    }

    private suspend fun answered(response: JSONObject?) {
        answering = false
        val status = response?.optString("status")
        when {
            status == "failed" -> events.onError(
                response.optJSONObject("status_details")?.optJSONObject("error")?.optString("message")?.ifBlank { null } ?: "Realtime response failed",
            )
            answerNext -> {
                answerNext = false
                answer()
            }
            status == "cancelled" -> rest()
            else -> playback.trySend(Playback.Over(answer))
        }
    }

    private fun heardOut() {
        speaking = false
        exchanged()
        rest()
    }

    /** What was asked and what was said of the answer, for the chat. */
    private fun exchanged() {
        events.onTurnCompleted(question, assistantText)
        question = ""
        assistantText = ""
    }

    private fun rest() = events.onPhase(
        when {
            over != null -> LiveVoicePhase.Listening
            speaking -> LiveVoicePhase.Speaking
            answering -> LiveVoicePhase.Thinking
            muted() -> LiveVoicePhase.Muted
            else -> LiveVoicePhase.Listening
        },
    )

    private fun event(type: String) = JSONObject().put("type", type)
}
