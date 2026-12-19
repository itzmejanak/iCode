package dev.icode.mobile.data.voice.live

import dev.icode.mobile.data.voice.speech.SpeechSocket
import dev.icode.mobile.data.voice.speech.VoiceOutput
import dev.icode.mobile.data.voice.speech.WholeSamples
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceTransport
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Native bidirectional OpenAI Realtime WebSocket session (Issue #67): streams 24 kHz PCM
 * continuously from the echo-cancelled microphone (`input_audio_buffer.append`), relies on
 * `server_vad` for natural turn taking and instant mid-sentence barge-in
 * (`input_audio_buffer.speech_started` -> flush `AudioTrack` + cancel active response), and plays
 * streaming `response.output_audio.delta` audio with live user + assistant transcripts.
 */
internal class OpenAiRealtimeSession(
    private val http: HttpClient,
    private val apiKey: String,
    private val audio: LiveAudioSource,
    private val outputFactory: () -> VoiceOutput,
    private val model: String = DEFAULT_MODEL,
    private val voice: String? = null,
    private val speed: Float? = null,
    private val instructions: String = DEFAULT_INSTRUCTIONS,
    private val muted: () -> Boolean = { false },
    private val baseUrl: String = DEFAULT_BASE,
) : LiveTransport {
    override val kind = LiveVoiceTransport.OpenAiRealtime

    private val commands = Channel<Command>(Channel.UNLIMITED)

    override suspend fun interrupt() {
        commands.trySend(Command.Interrupt)
    }

    override suspend fun onMuteChanged(muted: Boolean) {
        commands.trySend(Command.Mute(muted))
    }

    override suspend fun run(events: LiveTransportEvents) {
        val address = URLBuilder("$baseUrl/v1/realtime").apply {
            parameters.append("model", model)
        }.buildString()
        events.onPhase(LiveVoicePhase.Connecting)
        try {
            http.webSocket(address, { headers.append(HttpHeaders.Authorization, "Bearer $apiKey") }) {
                converse(events)
            }
        } catch (stopped: CancellationException) {
            throw stopped
        } catch (failure: Exception) {
            val detail = SpeechSocket.failureOf(failure, Url(address).host).detail ?: failure.message ?: "Connection lost"
            events.onError(detail)
        }
    }

    private suspend fun DefaultClientWebSocketSession.converse(events: LiveTransportEvents) = coroutineScope {
        val output = outputFactory()
        val playback = Channel<Playback>(Channel.UNLIMITED)
        val playerJob = launch { runPlayer(output, playback) }

        var responseInFlight = false
        var speaking = false
        var userBuffer = ""
        var assistantBuffer = ""
        var lastUserFinal = ""
        var samples = WholeSamples()

        fun flushPlaybackImmediately() {
            while (playback.tryReceive().isSuccess) { /* drop queued chunks */ }
            output.flush()
            samples = WholeSamples()
            speaking = false
        }

        suspend fun sendJson(payload: String) {
            try {
                send(Frame.Text(payload))
            } catch (_: ClosedSendChannelException) {
                // Socket already closing.
            } catch (cancelled: CancellationException) {
                currentCoroutineContext().ensureActive()
            }
        }

        sendJson(sessionUpdate())
        events.onPhase(if (muted()) LiveVoicePhase.Muted else LiveVoicePhase.Listening)

        val micJob = launch {
            audio.frames(RATE, onAec = events::onAecState)
                .catch { failure ->
                    if (failure is CancellationException) throw failure
                    events.onError(failure.message ?: "Microphone error")
                }
                .collect { pcm ->
                    if (!muted()) {
                        val frame = JSONObject()
                            .put("type", "input_audio_buffer.append")
                            .put("audio", Base64.getEncoder().encodeToString(pcm))
                            .toString()
                        sendJson(frame)
                    }
                }
        }

        val commandJob = launch {
            for (cmd in commands) {
                when (cmd) {
                    Command.Interrupt -> {
                        flushPlaybackImmediately()
                        if (responseInFlight) {
                            sendJson("""{"type":"response.cancel"}""")
                            responseInFlight = false
                        }
                        events.onPhase(LiveVoicePhase.Interrupted)
                        events.onPhase(if (muted()) LiveVoicePhase.Muted else LiveVoicePhase.Listening)
                    }
                    is Command.Mute -> {
                        if (cmd.muted) {
                            events.onPhase(LiveVoicePhase.Muted)
                        } else {
                            sendJson("""{"type":"input_audio_buffer.clear"}""")
                            events.onPhase(if (speaking) LiveVoicePhase.Speaking else LiveVoicePhase.Listening)
                        }
                    }
                }
            }
        }

        try {
            for (frame in incoming) {
                val message = (frame as? Frame.Text)?.let { runCatching { JSONObject(it.readText()) }.getOrNull() } ?: continue
                when (message.optString("type")) {
                    "input_audio_buffer.speech_started" -> {
                        // Server VAD detected user speech: barge-in immediately if assistant was speaking.
                        if (speaking || responseInFlight) {
                            flushPlaybackImmediately()
                            if (responseInFlight) {
                                sendJson("""{"type":"response.cancel"}""")
                                responseInFlight = false
                            }
                            events.onPhase(LiveVoicePhase.Interrupted)
                        }
                        userBuffer = ""
                        events.onUserTranscript("", final = false)
                        if (!muted()) events.onPhase(LiveVoicePhase.Listening)
                    }
                    "input_audio_buffer.speech_stopped" -> {
                        if (!muted()) events.onPhase(LiveVoicePhase.Thinking)
                    }
                    "conversation.item.input_audio_transcription.delta" -> {
                        userBuffer += message.optString("delta")
                        events.onUserTranscript(userBuffer, final = false)
                    }
                    "conversation.item.input_audio_transcription.completed" -> {
                        val transcript = message.optString("transcript").ifBlank { userBuffer }.trim()
                        userBuffer = transcript
                        lastUserFinal = transcript
                        events.onUserTranscript(transcript, final = true)
                    }
                    "response.created" -> {
                        responseInFlight = true
                        assistantBuffer = ""
                        events.onAssistantTranscript("", final = false)
                        if (!speaking) events.onPhase(LiveVoicePhase.Thinking)
                    }
                    "response.output_audio.delta" -> {
                        val b64 = message.optString("delta")
                        if (b64.isNotEmpty()) {
                            val pcm = samples.of(Base64.getDecoder().decode(b64))
                            if (pcm.isNotEmpty()) {
                                if (!speaking) {
                                    speaking = true
                                    events.onPhase(LiveVoicePhase.Speaking)
                                }
                                playback.send(Playback.Audio(pcm))
                            }
                        }
                    }
                    "response.output_audio_transcript.delta" -> {
                        assistantBuffer += message.optString("delta")
                        events.onAssistantTranscript(assistantBuffer, final = false)
                    }
                    "response.output_audio_transcript.done" -> {
                        val doneText = message.optString("transcript").ifBlank { assistantBuffer }.trim()
                        assistantBuffer = doneText
                        events.onAssistantTranscript(doneText, final = true)
                    }
                    "response.done" -> {
                        responseInFlight = false
                        val response = message.optJSONObject("response")
                        val status = response?.optString("status").orEmpty()
                        if (status == "failed") {
                            val err = response?.optJSONObject("status_details")?.optJSONObject("error")?.optString("message")
                            events.onError(err?.ifBlank { null } ?: "Realtime response failed")
                        } else if (status != "cancelled") {
                            playback.send(Playback.Drain {
                                speaking = false
                                events.onTurnCompleted(lastUserFinal, assistantBuffer)
                                lastUserFinal = ""
                                events.onPhase(if (muted()) LiveVoicePhase.Muted else LiveVoicePhase.Listening)
                            })
                        } else {
                            speaking = false
                            events.onPhase(if (muted()) LiveVoicePhase.Muted else LiveVoicePhase.Listening)
                        }
                    }
                    "error" -> {
                        val err = message.optJSONObject("error")?.optString("message")?.ifBlank { null }
                        // Benign cancel race when response already finished.
                        if (err != null && !err.contains("no active response", ignoreCase = true)) {
                            events.onError(err)
                        }
                    }
                }
            }
        } finally {
            micJob.cancel()
            commandJob.cancel()
            playback.close()
            output.close()
            playerJob.cancel()
        }
    }

    private suspend fun runPlayer(output: VoiceOutput, playback: Channel<Playback>) {
        for (item in playback) {
            when (item) {
                is Playback.Audio -> output.play(item.pcm, RATE)
                is Playback.Drain -> {
                    output.drain()
                    item.onDrained()
                }
            }
        }
    }

    private fun sessionUpdate(): String {
        val input = JSONObject()
            .put("format", JSONObject().put("type", "audio/pcm").put("rate", RATE))
            .put("transcription", JSONObject().put("model", TRANSCRIPTION_MODEL))
            .put(
                "turn_detection",
                JSONObject()
                    .put("type", "server_vad")
                    .put("create_response", true)
                    .put("interrupt_response", true),
            )
        val out = JSONObject()
            .put("format", JSONObject().put("type", "audio/pcm").put("rate", RATE))
            .apply {
                voice?.let { put("voice", it) }
                speed?.let { put("speed", it.toDouble()) }
            }
        val session = JSONObject()
            .put("type", "realtime")
            .put("output_modalities", JSONArray(listOf("audio")))
            .put("instructions", instructions)
            .put("audio", JSONObject().put("input", input).put("output", out))
        return JSONObject().put("type", "session.update").put("session", session).toString()
    }

    private sealed interface Command {
        data object Interrupt : Command
        data class Mute(val muted: Boolean) : Command
    }

    private sealed interface Playback {
        class Audio(val pcm: ByteArray) : Playback
        class Drain(val onDrained: () -> Unit) : Playback
    }

    internal companion object {
        const val RATE = 24_000
        const val DEFAULT_BASE = "wss://api.openai.com"
        const val DEFAULT_MODEL = "gpt-realtime-2.1-mini"
        const val TRANSCRIPTION_MODEL = "gpt-4o-mini-transcribe"
        const val DEFAULT_INSTRUCTIONS = "You are iCode's live voice assistant. Respond naturally, concisely, and conversationally as spoken dialogue. Avoid long bullet lists or raw code dumps unless asked."
    }
}
