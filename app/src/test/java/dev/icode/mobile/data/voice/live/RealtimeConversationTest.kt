package dev.icode.mobile.data.voice.live

import dev.icode.mobile.data.voice.speech.SpeechServer
import dev.icode.mobile.data.voice.speech.VoiceOutput
import dev.icode.mobile.data.voice.speech.pcm
import dev.icode.mobile.domain.voice.LiveVoicePhase
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import java.util.Base64
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Who speaks when with OpenAI Realtime (#67, #80), which says only that something was heard. */
class RealtimeConversationTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val sent = Collections.synchronizedList(mutableListOf<String>())
    private val output = FakeOutput()
    private val events = Events()
    private val conversation = RealtimeConversation(output, { false }, events) { sent += it.getString("type") }

    @After
    fun tearDown() = scope.cancel()

    private fun receive(type: String, vararg fields: Pair<String, Any>) =
        runBlocking { conversation.received(JSONObject(fields.toMap()).put("type", type)) }

    /** The user says [words], and the assistant starts to answer aloud. */
    private fun answering(words: String) {
        scope.launch { conversation.play() }
        said("a", words)
        receive("response.created")
        receive("response.output_audio.delta", "delta" to SOUND)
        receive("response.output_audio_transcript.done", "transcript" to "It is noon.")
    }

    private fun said(item: String, words: String) {
        receive("input_audio_buffer.speech_started", "item_id" to item)
        receive("input_audio_buffer.committed", "item_id" to item)
        receive("conversation.item.input_audio_transcription.completed", "item_id" to item, "transcript" to words)
    }

    private fun done(status: String = "completed") = receive("response.done", "response" to JSONObject().put("status", status))

    @Test
    fun `a noise over the answer pauses it, and it goes on from there`() {
        answering("What time is it?")
        receive("input_audio_buffer.speech_started", "item_id" to "b")
        assertTrue(output.held)
        receive("input_audio_buffer.committed", "item_id" to "b")
        receive("conversation.item.input_audio_transcription.completed", "item_id" to "b", "transcript" to "")
        assertFalse(output.held)
        assertEquals("Nothing is cancelled or asked again; the noise is forgotten", listOf("response.create", "conversation.item.delete"), sent.toList())
        assertEquals(0, output.flushed)
        assertEquals(0, events.cutIns)
        assertFalse("nobody speaks any more", events.voices.last())
        done()
        assertEquals(listOf("What time is it?" to "It is noon."), events.turns)
    }

    @Test
    fun `words over the answer stop it, and are answered once it has`() {
        answering("What time is it?")
        said("b", "And in Tokyo?")
        assertEquals(listOf("response.create", "response.cancel"), sent.toList())
        assertEquals(1, output.flushed)
        assertEquals(1, events.cutIns)
        assertFalse(output.held)
        // What was still on its way is not heard.
        val played = output.played
        receive("response.output_audio.delta", "delta" to SOUND)
        assertEquals(played, output.played)
        done("cancelled")
        assertEquals("response.create", sent.last())
        receive("response.created")
        receive("response.output_audio_transcript.done", "transcript" to "Nine in the evening.")
        done()
        assertEquals(listOf("What time is it?" to "It is noon.", "And in Tokyo?" to "Nine in the evening."), events.turns)
    }

    @Test
    fun `stop only stops it, and another app's sound only pauses it`() {
        answering("Tell me a story")
        runBlocking { conversation.pause(true) }
        assertTrue(output.held)
        // A noise that comes and goes meanwhile does not start it again.
        said("b", "")
        assertTrue(output.held)
        runBlocking { conversation.pause(false) }
        assertFalse(output.held)
        said("c", "Stop.")
        done("cancelled")
        assertEquals(listOf("response.create", "conversation.item.delete", "response.cancel"), sent.toList())
        assertEquals(LiveVoicePhase.Listening, events.phases.last())
    }

    @Test
    fun `a tap cuts it short, the phone taking the sound away does not`() {
        answering("Tell me a story")
        runBlocking { conversation.interrupt(byUser = false) }
        assertEquals(0, events.cutIns)
        done("cancelled")
        answering("Tell me another")
        runBlocking { conversation.interrupt(byUser = true) }
        assertEquals(1, events.cutIns)
        done("cancelled")
        runBlocking { conversation.interrupt(byUser = true) }
        assertEquals("nothing was said", 1, events.cutIns)
    }

    @Test
    fun `words cut off as the microphone closes do not hold the voice for ever`() {
        answering("Tell me a story")
        receive("input_audio_buffer.speech_started", "item_id" to "b")
        assertTrue(output.held)
        runBlocking { conversation.mute(true) }
        assertFalse(output.held)
        // While another app has the sound for a moment, it waits all the same.
        runBlocking { conversation.pause(true) }
        runBlocking { conversation.mute(true) }
        assertTrue(output.held)
        runBlocking { conversation.mute(false) }
        assertEquals("what was begun is not sent", "input_audio_buffer.clear", sent.last())
    }

    @Test
    fun `over the socket it leaves turns to iCode, sends the microphone, and plays the answer`() = runBlocking {
        val received = Collections.synchronizedList(mutableListOf<JSONObject>())
        val answered = CompletableDeferred<Unit>()
        val server = SpeechServer {
            routing {
                webSocket("/v1/realtime") {
                    for (frame in incoming) {
                        val message = JSONObject((frame as Frame.Text).readText()).also { received += it }
                        when (message.getString("type")) {
                            "input_audio_buffer.append" -> {
                                send(Frame.Text("""{"type":"input_audio_buffer.speech_started","item_id":"a"}"""))
                                send(Frame.Text("""{"type":"input_audio_buffer.committed","item_id":"a"}"""))
                                send(Frame.Text("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"a","transcript":"What time is it?"}"""))
                            }
                            "response.create" -> {
                                send(Frame.Text("""{"type":"response.created"}"""))
                                send(Frame.Text("""{"type":"response.output_audio.delta","delta":"$SOUND"}"""))
                                send(Frame.Text("""{"type":"response.output_audio_transcript.done","transcript":"It is noon."}"""))
                                send(Frame.Text("""{"type":"response.done","response":{"status":"completed"}}"""))
                                answered.complete(Unit)
                            }
                        }
                    }
                }
            }
        }
        val muted = MutableStateFlow(true)
        val open = MutableStateFlow(false)
        val microphone = object : LiveAudioSource {
            override fun frames(rate: Int, onAec: (Boolean) -> Unit) = flow {
                open.value = true
                emit(pcm(960, 500))
                awaitCancellation()
            }.onCompletion { open.value = false }
        }
        try {
            val session = OpenAiRealtimeSession(server.http, "sk-test", microphone, { output }, muted = muted, baseUrl = "ws://127.0.0.1:${server.port}")
            val job = scope.launch(Dispatchers.Default) { session.run(events) }
            withTimeout(8_000) {
                while (received.isEmpty()) delay(5)
                delay(100)
                assertFalse("muted, the microphone is closed", open.value)
                muted.value = false
                answered.await()
                events.completed.await()
                assertTrue(open.value)
                muted.value = true
                open.first { !it }
            }
            job.cancel()
            val input = received.first().getJSONObject("session").getJSONObject("audio").getJSONObject("input")
            assertFalse(input.getJSONObject("turn_detection").getBoolean("interrupt_response"))
            assertFalse(input.getJSONObject("turn_detection").getBoolean("create_response"))
            assertEquals("far_field", input.getJSONObject("noise_reduction").getString("type"))
            assertNull(events.error)
            assertEquals(listOf("What time is it?" to "It is noon."), events.turns)
            assertTrue(output.played > 0)
        } finally {
            server.close()
        }
    }

    @Test
    fun `a key that is refused is said in iCode's words, not as a number`() = runBlocking {
        val server = SpeechServer { routing { get("/v1/realtime") { call.respondText("no", status = HttpStatusCode.Unauthorized) } } }
        val silent = object : LiveAudioSource { override fun frames(rate: Int, onAec: (Boolean) -> Unit) = emptyFlow<ByteArray>() }
        try {
            val session = OpenAiRealtimeSession(server.http, "sk-test", silent, { output }, baseUrl = "ws://127.0.0.1:${server.port}")
            withTimeout(8_000) { session.run(events) }
            assertEquals("OpenAI refused the key", events.error)
        } finally {
            server.close()
        }
    }

    private class FakeOutput : VoiceOutput {
        @Volatile var played = 0
        @Volatile var flushed = 0
        @Volatile var held = false
        override suspend fun play(pcm: ByteArray, rate: Int) { played++ }
        override suspend fun drain() = Unit
        override fun flush() { flushed++ }
        override fun hold(on: Boolean) { held = on }
        override fun close() = Unit
    }

    private class Events : LiveTransportEvents {
        val phases: MutableList<LiveVoicePhase> = Collections.synchronizedList(mutableListOf())
        val turns: MutableList<Pair<String, String>> = Collections.synchronizedList(mutableListOf())
        val completed = CompletableDeferred<Unit>()
        @Volatile var cutIns = 0
        override fun onCutIn() { cutIns++ }
        override fun onPhase(phase: LiveVoicePhase) { phases += phase }
        override fun onAecState(active: Boolean) = Unit
        val voices: MutableList<Boolean> = Collections.synchronizedList(mutableListOf())
        override fun onVoice(speaks: Boolean) { voices += speaks }
        override fun onUserTranscript(text: String) = Unit
        override fun onAssistantTranscript(text: String) = Unit
        override fun onTurnCompleted(userText: String, assistantText: String) {
            turns += userText to assistantText
            completed.complete(Unit)
        }
        var error: String? = null
        override fun onError(message: String) { error = message }
    }

    private companion object {
        val SOUND: String = Base64.getEncoder().encodeToString(pcm(960, 1200))
    }
}
