package dev.icode.mobile.data.voice.live

import dev.icode.mobile.data.voice.speech.SpeechServer
import dev.icode.mobile.data.voice.speech.VoiceOutput
import dev.icode.mobile.data.voice.speech.pcm
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantTurnEnd
import dev.icode.mobile.domain.voice.Heard
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceTurnSample
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import java.util.Base64
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for Issue #67 real-time voice conversation mode:
 * - Adaptive [BargeInDetector] noise rejection & sustained speech triggering
 * - [OpenAiRealtimeSession] bidirectional WebSocket audio streaming, transcripts, and instant barge-in
 * - [PipelineLiveSession] continuous multi-turn loop, AEC-gated voice barge-in, and #68 non-AEC guard
 */
class LiveVoiceSessionTest {

    @Test
    fun `BargeInDetector ignores ambient noise and spikes but triggers on sustained speech`() {
        val detector = BargeInDetector(requiredFrames = 5)
        // Warmup + ambient noise never triggers.
        repeat(20) { assertFalse(detector.observe(0.10f)) }
        // Single transient click does not trigger.
        assertFalse(detector.observe(0.85f))
        assertFalse(detector.observe(0.10f))
        // Sustained human speech triggers on frame 5.
        repeat(4) { assertFalse(detector.observe(0.75f)) }
        assertTrue(detector.observe(0.75f))
    }

    @Test
    fun `OpenAiRealtimeSession streams bidirectional audio, records turns, and flushes immediately on barge-in`() = runBlocking {
        val receivedByServer = Collections.synchronizedList(mutableListOf<String>())
        val audioUploaded = AtomicInteger(0)
        val gotCancel = CompletableDeferred<Unit>()
        val completedTurn = CompletableDeferred<Pair<String, String>>()

        lateinit var script: suspend DefaultWebSocketServerSession.() -> Unit
        val server = SpeechServer {
            routing {
                webSocket("/v1/realtime") { script() }
            }
        }
        try {
            script = {
                // 1. Expect session.update first.
                val first = (incoming.receive() as Frame.Text).readText()
                receivedByServer += first
                val reader = launch {
                    for (frame in incoming) {
                        val txt = (frame as? Frame.Text)?.readText() ?: continue
                        if (txt.contains("input_audio_buffer.append")) {
                            audioUploaded.incrementAndGet()
                        } else {
                            receivedByServer += txt
                            if (txt.contains("response.cancel")) gotCancel.complete(Unit)
                        }
                    }
                }
                // Wait until at least one mic frame arrives.
                withTimeout(3_000) { while (audioUploaded.get() < 1) delay(10) }

                // 2. Turn 1: user speaks, server streams audio + transcript, completes turn.
                send(Frame.Text("""{"type":"input_audio_buffer.speech_started"}"""))
                send(Frame.Text("""{"type":"conversation.item.input_audio_transcription.completed","transcript":"What time is it?"}"""))
                send(Frame.Text("""{"type":"response.created"}"""))
                val audioB64 = Base64.getEncoder().encodeToString(pcm(960, 1200))
                send(Frame.Text("""{"type":"response.output_audio.delta","delta":"$audioB64"}"""))
                send(Frame.Text("""{"type":"response.output_audio_transcript.delta","delta":"It is noon."}"""))
                send(Frame.Text("""{"type":"response.output_audio_transcript.done","transcript":"It is noon."}"""))
                send(Frame.Text("""{"type":"response.done","response":{"status":"completed"}}"""))

                completedTurn.await()

                // 3. Turn 2: response starts speaking, then user barges in mid-sentence!
                send(Frame.Text("""{"type":"response.created"}"""))
                send(Frame.Text("""{"type":"response.output_audio.delta","delta":"$audioB64"}"""))
                delay(40)
                send(Frame.Text("""{"type":"input_audio_buffer.speech_started"}"""))
                gotCancel.await()
                reader.cancel()
            }

            val playedBytes = AtomicInteger(0)
            val flushCount = AtomicInteger(0)
            val fakeOutput = object : VoiceOutput {
                override suspend fun play(pcm: ByteArray, rate: Int) { playedBytes.addAndGet(pcm.size) }
                override suspend fun drain() = Unit
                override fun flush() { flushCount.incrementAndGet() }
                override fun close() = Unit
            }
            val fakeMic = object : LiveAudioSource {
                override fun frames(rate: Int, onAec: (Boolean) -> Unit) = flow {
                    onAec(true)
                    repeat(5) {
                        emit(pcm(960, 500))
                        delay(20)
                    }
                    awaitCancellation()
                }
            }
            val phases = Collections.synchronizedList(mutableListOf<LiveVoicePhase>())
            val session = OpenAiRealtimeSession(
                http = server.http,
                apiKey = "sk-live-test",
                audio = fakeMic,
                outputFactory = { fakeOutput },
                baseUrl = "ws://127.0.0.1:${server.port}",
            )

            val job = launch {
                session.run(object : LiveTransportEvents {
                    override fun onPhase(phase: LiveVoicePhase) { phases += phase }
                    override fun onAecState(active: Boolean) = Unit
                    override fun onUserTranscript(text: String, final: Boolean) = Unit
                    override fun onAssistantTranscript(text: String, final: Boolean) = Unit
                    override fun onTurnCompleted(userText: String, assistantText: String) {
                        completedTurn.complete(userText to assistantText)
                    }
                    override fun onError(message: String) = Unit
                })
            }

            withTimeout(8_000) {
                val (u, a) = completedTurn.await()
                assertEquals("What time is it?", u)
                assertEquals("It is noon.", a)
                gotCancel.await()
            }
            job.cancel()

            val update = JSONObject(receivedByServer.first())
            assertEquals("session.update", update.getString("type"))
            assertEquals("realtime", update.getJSONObject("session").getString("type"))
            assertTrue("Mic PCM frames must stream continuously", audioUploaded.get() >= 1)
            assertTrue("Output PCM must have played", playedBytes.get() > 0)
            assertTrue("Mid-sentence barge-in must flush output immediately", flushCount.get() >= 1)
            assertTrue("Phases must include Interrupted on barge-in", LiveVoicePhase.Interrupted in phases)
        } finally {
            server.close()
        }
    }

    @Test
    fun `PipelineLiveSession loops hands-free across turns and supports AEC-gated voice barge-in`() = runBlocking {
        val stateHolder = ICodeStateHolder()
        val sentPrompts = Collections.synchronizedList(mutableListOf<String>())
        val hushed = AtomicInteger(0)
        val stoppedAssistant = AtomicInteger(0)
        val hearingStarts = AtomicInteger(0)
        val pcmBus = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
        var aecActive = true
        val bargeInMic = object : LiveAudioSource {
            override fun frames(rate: Int, onAec: (Boolean) -> Unit) = flow {
                onAec(aecActive)
                pcmBus.collect { emit(it) }
            }
        }
        val phases = Collections.synchronizedList(mutableListOf<LiveVoicePhase>())
        val metrics = Collections.synchronizedList(mutableListOf<VoiceTurnSample>())
        val turnDone = CompletableDeferred<Pair<String, String>>()
        val secondListenStarted = CompletableDeferred<Unit>()

        val session = PipelineLiveSession(
            snapshots = stateHolder.snapshot,
            assistantLive = stateHolder.assistantLive,
            from = VoiceFrom.Live,
            startHearing = {
                val count = hearingStarts.incrementAndGet()
                if (count == 2) secondListenStarted.complete(Unit)
            },
            stopHearing = {},
            sendAssistant = { sentPrompts += it },
            stopAssistant = { stoppedAssistant.incrementAndGet() },
            hushSpeechAndWait = {
                hushed.incrementAndGet()
                stateHolder.update { it.copy(voice = it.voice.copy(speaking = false, ttsActive = false)) }
                true
            },
            bargeInAudio = bargeInMic,
            muted = { false },
        )

        val job = launch {
            session.run(object : LiveTransportEvents {
                override fun onPhase(phase: LiveVoicePhase) { phases += phase }
                override fun onAecState(active: Boolean) = Unit
                override fun onUserTranscript(text: String, final: Boolean) = Unit
                override fun onAssistantTranscript(text: String, final: Boolean) = Unit
                override fun onTurnCompleted(userText: String, assistantText: String) {
                    if (!turnDone.isCompleted) turnDone.complete(userText to assistantText)
                }
                override fun onMetricsSample(sample: VoiceTurnSample) { metrics += sample }
                override fun onError(message: String) = Unit
            })
        }

        try {
            withTimeout(5_000) {
                while (hearingStarts.get() < 1) delay(10)
                // Turn 1: user speaks -> assistant replies & speaks -> user barges in with AEC voice!
                stateHolder.update { it.copy(voice = it.voice.copy(heard = Heard(1L, VoiceFrom.Live, "Explain Coroutines", final = true))) }
                assertFalse("Live hearings must stay isolated from Bubble composer", stateHolder.current.voice.listening(VoiceFrom.Bubble))
                assertFalse("Live hearings must stay isolated from Chat composer", stateHolder.current.voice.listening(VoiceFrom.Chat))
                while (sentPrompts.isEmpty()) delay(10)
                assertEquals("Explain Coroutines", sentPrompts.first())

                // Assistant starts speaking.
                stateHolder.update {
                    it.copy(
                        assistant = it.assistant.copy(messages = listOf(AssistantMessage.User("Explain Coroutines"), AssistantMessage.Reply("Coroutines are lightweight..."))),
                        voice = it.voice.copy(speaking = true, ttsActive = true),
                    )
                }
                while (LiveVoicePhase.Speaking !in phases) delay(10)

                // Feed 8 warmup quiet frames then 14 loud human speech frames to trigger AEC barge-in.
                repeat(10) { pcmBus.emit(pcm(640, 200)); delay(5) }
                repeat(15) { pcmBus.emit(pcm(640, 22_000)); delay(5) }

                // Pipeline must flush TTS, cancel assistant, emit Interrupted, and start listening Turn 2 automatically!
                secondListenStarted.await()
                assertTrue("TTS must be hushed on voice barge-in", hushed.get() >= 1)
                assertTrue("Interrupted phase must be emitted", LiveVoicePhase.Interrupted in phases)
                assertTrue("Barge-in sample must record bargeInStopMs", metrics.any { it.interrupted && it.bargeInStopMs != null })

                // Turn 2: complete normally without interruption.
                stateHolder.update {
                    it.copy(
                        voice = it.voice.copy(heard = Heard(2L, VoiceFrom.Live, "Keep it short", final = true)),
                    )
                }
                while (sentPrompts.size < 2) delay(10)
                stateHolder.update {
                    it.copy(
                        assistant = it.assistant.copy(
                            messages = it.assistant.messages + listOf(AssistantMessage.User("Keep it short"), AssistantMessage.Reply("Got it.")),
                            ended = AssistantTurnEnd(null, 1, false),
                        ),
                        voice = it.voice.copy(speaking = true, ttsActive = true),
                    )
                }
                delay(40)
                stateHolder.update { it.copy(voice = it.voice.copy(speaking = false, ttsActive = false)) }

                val (u, a) = turnDone.await()
                assertEquals("Keep it short", u)
                assertEquals("Got it.", a)
            }
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `PipelineLiveSession does not deadlock when LiveVoiceCoordinator mirrors phase into VoiceState`() = runBlocking {
        val stateHolder = ICodeStateHolder()
        val hearingStarts = AtomicInteger(0)
        val secondListenStarted = CompletableDeferred<Unit>()
        val turnDone = CompletableDeferred<Pair<String, String>>()
        val metrics = Collections.synchronizedList(mutableListOf<VoiceTurnSample>())
        val quietMic = object : LiveAudioSource {
            override fun frames(rate: Int, onAec: (Boolean) -> Unit) = flow<ByteArray> {
                onAec(false)
                awaitCancellation()
            }
        }

        val session = PipelineLiveSession(
            snapshots = stateHolder.snapshot,
            assistantLive = stateHolder.assistantLive,
            from = VoiceFrom.Live,
            startHearing = { if (hearingStarts.incrementAndGet() == 2) secondListenStarted.complete(Unit) },
            stopHearing = {},
            sendAssistant = {},
            stopAssistant = {},
            hushSpeechAndWait = { false },
            bargeInAudio = quietMic,
            muted = { false },
        )

        val job = launch {
            session.run(object : LiveTransportEvents {
                // Mirror LiveVoiceCoordinator behavior: write live.phase directly into stateHolder.
                override fun onPhase(phase: LiveVoicePhase) {
                    stateHolder.update { it.copy(voice = it.voice.copy(live = it.voice.live.copy(phase = phase))) }
                }
                override fun onAecState(active: Boolean) = Unit
                override fun onUserTranscript(text: String, final: Boolean) = Unit
                override fun onAssistantTranscript(text: String, final: Boolean) = Unit
                override fun onTurnCompleted(userText: String, assistantText: String) {
                    if (!turnDone.isCompleted) turnDone.complete(userText to assistantText)
                }
                override fun onMetricsSample(sample: VoiceTurnSample) { metrics += sample }
                override fun onError(message: String) = Unit
            })
        }

        try {
            withTimeout(5_000) {
                while (hearingStarts.get() < 1) delay(10)
                stateHolder.update { it.copy(voice = it.voice.copy(heard = Heard(1L, VoiceFrom.Live, "Hi", final = true))) }
                delay(30)
                stateHolder.update {
                    it.copy(
                        assistant = it.assistant.copy(
                            messages = listOf(AssistantMessage.User("Hi"), AssistantMessage.Reply("Hello!")),
                            ended = AssistantTurnEnd(null, 1, false),
                        ),
                        voice = it.voice.copy(speaking = true, ttsActive = true),
                    )
                }
                while (stateHolder.current.voice.live.phase != LiveVoicePhase.Speaking) delay(10)
                // TTS finishes while live.phase is still Speaking (the exact P0 circular condition!).
                stateHolder.update { it.copy(voice = it.voice.copy(speaking = false, ttsActive = false)) }
                val (u, a) = turnDone.await()
                assertEquals("Hi", u)
                assertEquals("Hello!", a)
                secondListenStarted.await()
                assertTrue("Metrics sample must record speechEndToFirstAudioMs", metrics.single().speechEndToFirstAudioMs != null)
            }
        } finally {
            job.cancel()
        }
    }

    @Test
    fun `PipelineLiveSession surfaces assistant failure instead of repeating previous reply`() = runBlocking {
        val stateHolder = ICodeStateHolder()
        // Pre-populate an earlier reply that must NOT be leaked when the new turn fails.
        stateHolder.update {
            it.copy(assistant = it.assistant.copy(messages = listOf(AssistantMessage.User("old"), AssistantMessage.Reply("Old reply"))))
        }
        val errorSeen = CompletableDeferred<String>()
        val listenStarted = CompletableDeferred<Unit>()
        val completed = AtomicInteger(0)
        val quietMic = object : LiveAudioSource {
            override fun frames(rate: Int, onAec: (Boolean) -> Unit) = flow<ByteArray> { awaitCancellation() }
        }

        val session = PipelineLiveSession(
            snapshots = stateHolder.snapshot,
            assistantLive = stateHolder.assistantLive,
            from = VoiceFrom.Live,
            startHearing = { listenStarted.complete(Unit) },
            stopHearing = {},
            sendAssistant = {
                stateHolder.update { it.copy(assistant = it.assistant.copy(failure = "Network timeout")) }
            },
            stopAssistant = {},
            hushSpeechAndWait = { false },
            bargeInAudio = quietMic,
            muted = { false },
        )

        val job = launch {
            session.run(object : LiveTransportEvents {
                override fun onPhase(phase: LiveVoicePhase) = Unit
                override fun onAecState(active: Boolean) = Unit
                override fun onUserTranscript(text: String, final: Boolean) = Unit
                override fun onAssistantTranscript(text: String, final: Boolean) = Unit
                override fun onTurnCompleted(userText: String, assistantText: String) { completed.incrementAndGet() }
                override fun onError(message: String) { errorSeen.complete(message) }
            })
        }

        try {
            withTimeout(5_000) {
                listenStarted.await()
                stateHolder.update { it.copy(voice = it.voice.copy(heard = Heard(1L, VoiceFrom.Live, "New prompt", final = true))) }
                assertEquals("Network timeout", errorSeen.await())
                assertEquals("onTurnCompleted must never fire on failed turn", 0, completed.get())
            }
        } finally {
            job.cancel()
        }
    }
}
