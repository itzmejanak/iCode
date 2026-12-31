package dev.icode.mobile.data.voice.live

import dev.icode.mobile.data.voice.speech.SpeechSocket
import dev.icode.mobile.data.voice.speech.VoiceOutput
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceTransport
import dev.icode.mobile.domain.voice.SpeechFailure
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceTrouble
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Native bidirectional OpenAI Realtime WebSocket session (Issue #67): streams 24 kHz PCM
 * continuously from the echo-cancelled microphone (`input_audio_buffer.append`) and plays streaming
 * `response.output_audio.delta` audio with live user + assistant transcripts. Who speaks when is
 * [RealtimeConversation]'s.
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
    private val muted: StateFlow<Boolean> = MutableStateFlow(false),
    private val baseUrl: String = DEFAULT_BASE,
    /** A connection that failed, in iCode's words. */
    private val failed: (SpeechFailure, String?) -> String = { failure, detail -> SpeechRules.words(failure, VoiceTrouble.ASSISTANTS, detail, SpeechWay.Speaking) },
) : LiveTransport {
    override val kind = LiveVoiceTransport.OpenAiRealtime

    /** What the user or the phone asks of the conversation, in order; it may not be open yet. */
    private val asks = Channel<suspend RealtimeConversation.() -> Unit>(Channel.UNLIMITED)

    override fun interrupt() {
        asks.trySend { interrupt(byUser = true) }
    }

    override fun pause(on: Boolean) {
        asks.trySend { pause(on) }
    }

    override suspend fun quiet() {
        asks.trySend { interrupt(byUser = false) }
    }

    override fun onMuteChanged(muted: Boolean) {
        asks.trySend { mute(muted) }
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
            val why = SpeechSocket.failureOf(failure, Url(address).host)
            events.onError(failed(why.failure, why.detail))
        }
    }

    private suspend fun DefaultClientWebSocketSession.converse(events: LiveTransportEvents) = coroutineScope {
        suspend fun sendJson(message: JSONObject) {
            try {
                send(Frame.Text(message.toString()))
            } catch (_: ClosedSendChannelException) {
                // Socket already closing.
            } catch (cancelled: CancellationException) {
                currentCoroutineContext().ensureActive()
            }
        }

        val conversation = RealtimeConversation(outputFactory(), { muted.value }, events, ::sendJson)
        sendJson(sessionUpdate())
        events.onPhase(if (muted.value) LiveVoicePhase.Muted else LiveVoicePhase.Listening)
        val jobs = listOf(
            launch { conversation.play() },
            launch { for (ask in asks) conversation.ask() },
            launch {
                // Muted, the microphone is closed.
                muted.collectLatest { off ->
                    if (off) return@collectLatest
                    audio.frames(RATE, onAec = events::onAecState)
                        .catch { failure ->
                            if (failure is CancellationException) throw failure
                            events.onError(failure.message ?: "Microphone error")
                        }
                        .collect { pcm -> sendJson(JSONObject().put("type", "input_audio_buffer.append").put("audio", Base64.getEncoder().encodeToString(pcm))) }
                }
            },
        )
        try {
            for (frame in incoming) {
                (frame as? Frame.Text)?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }?.let { conversation.received(it) }
            }
        } finally {
            jobs.forEach { it.cancel() }
            conversation.close()
        }
    }

    private fun sessionUpdate(): JSONObject {
        val input = JSONObject()
            .put("format", JSONObject().put("type", "audio/pcm").put("rate", RATE))
            // The room's noise is taken out before anything decides that someone speaks.
            .put("noise_reduction", JSONObject().put("type", "far_field"))
            .put("transcription", JSONObject().put("model", TRANSCRIPTION_MODEL))
            // iCode decides what a sound means, and when to answer ([RealtimeConversation]).
            .put(
                "turn_detection",
                JSONObject()
                    .put("type", "server_vad")
                    .put("create_response", false)
                    .put("interrupt_response", false),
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
        return JSONObject().put("type", "session.update").put("session", session)
    }

    internal companion object {
        const val RATE = 24_000
        const val DEFAULT_BASE = "wss://api.openai.com"
        const val DEFAULT_MODEL = "gpt-realtime-2.1-mini"
        const val TRANSCRIPTION_MODEL = "gpt-4o-mini-transcribe"
        const val DEFAULT_INSTRUCTIONS = "You are iCode's live voice assistant. Respond naturally, concisely, and conversationally as spoken dialogue. Avoid long bullet lists or raw code dumps unless asked."
    }
}
