package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.assistant.InMemoryPreferences
import dev.icode.mobile.data.voice.speech.ProviderFailed
import dev.icode.mobile.data.voice.speech.VoiceOutput
import dev.icode.mobile.data.voice.speech.VoiceRequest
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.SpeechFailure
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LocalVoiceEngineTest {
    private val tempDir: File = Files.createTempDirectory("local-voice-engine-test").toFile()

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun installStub(spec: LocalModelSpec): LocalModelStore {
        val store = LocalModelStore(tempDir, InMemoryPreferences())
        spec.requiredFiles.forEach { rel ->
            File(store.modelDir(spec), rel).apply {
                parentFile?.mkdirs()
                writeText("stub")
            }
        }
        return store
    }

    @Test
    fun `missing local TTS model throws honest Unavailable error`() = runBlocking {
        val store = LocalModelStore(tempDir, InMemoryPreferences())
        val runtime = LocalTtsRuntime(store)
        val engine = LocalVoiceEngine(store, runtime, output = { FakeOutput() })
        val ch = Channel<String>(capacity = 1).apply { close() }
        try {
            engine.speak(ch, VoiceRequest()) {}
            fail("Expected ProviderFailed")
        } catch (err: ProviderFailed) {
            assertEquals(SpeechFailure.Unavailable, err.failure)
        } finally {
            runtime.release(wait = true)
        }
    }

    @Test
    fun `pipelines normalized sentences without dropping speaking state between them`() = runBlocking {
        val spec = LocalModelCatalog.byId(LocalModelCatalog.DEFAULT_TTS)!!
        val store = installStub(spec)
        val runtime = LocalTtsRuntime(store)
        val seenTexts = mutableListOf<String>()
        var seenSid = -1
        var seenSpeed = 0f
        val output = FakeOutput()
        val backend = object : LocalTtsBackend {
            override val spec: LocalModelSpec = spec
            override val sampleRate: Int = 24_000
            override val numSpeakers: Int = spec.speakers.size
            override fun synthesize(text: String, speakerId: Int, speed: Float, onChunk: (FloatArray) -> Boolean) {
                seenTexts += text
                seenSid = speakerId
                seenSpeed = speed
                onChunk(FloatArray(480) { 0.25f })
            }
        }
        val engine = LocalVoiceEngine(store, runtime, output = { output }, backendFactory = { backend })
        val sentences = Channel<String>(capacity = 4).apply {
            trySend("Version v1.2.0 is ready in 50 ms.")
            trySend("Battery is at 80%.")
            close()
        }
        val playingStates = mutableListOf<Boolean>()
        engine.speak(sentences, VoiceRequest(voice = "af_bella", speed = 1.25f)) { playingStates += it }
        assertEquals(1, seenSid)
        assertEquals(1.25f, seenSpeed, 0.001f)
        assertEquals(
            listOf("Version version 1 point 2 point 0 is ready in 50 milliseconds.", "Battery is at 80 percent."),
            seenTexts,
        )
        assertEquals(2, output.playedChunks)
        assertTrue(output.closed)
        assertEquals(listOf(true, false), playingStates)
        assertEquals(0, LocalVoiceEngine.resolveSpeakerId("unknown", spec.speakers, spec.speakers.size))
        assertEquals(5, LocalVoiceEngine.resolveSpeakerId("5", spec.speakers, spec.speakers.size))
        val pcm = LocalVoiceEngine.floatToPcm16(floatArrayOf(-1f, 0f, 1f))
        assertEquals(6, pcm.size)
        runtime.release(wait = true)
    }

    @Test
    fun `synthesis failure after a partial chunk reaches the session`() = runBlocking {
        val spec = LocalModelCatalog.byId(LocalModelCatalog.DEFAULT_TTS)!!
        val store = installStub(spec)
        val runtime = LocalTtsRuntime(store)
        val output = FakeOutput()
        val backend = object : LocalTtsBackend {
            override val spec: LocalModelSpec = spec
            override val sampleRate: Int = 24_000
            override val numSpeakers: Int = 1
            override fun synthesize(text: String, speakerId: Int, speed: Float, onChunk: (FloatArray) -> Boolean) {
                onChunk(FloatArray(240) { 0.1f })
                error("Synthesis failed after partial audio")
            }
        }
        val engine = LocalVoiceEngine(store, runtime, output = { output }, backendFactory = { backend })
        val sentences = Channel<String>(capacity = 1).apply { trySend("A partial reply."); close() }
        try {
            val failure = runCatching { engine.speak(sentences, VoiceRequest()) {} }.exceptionOrNull()
            assertEquals("Synthesis failed after partial audio", failure?.message)
            assertEquals(1, output.playedChunks)
            assertTrue(output.closed)
        } finally {
            runtime.release(wait = true)
        }
    }

    @Test
    fun `cancellation immediately stops synthesis callback and closes output`() = runBlocking {
        val spec = LocalModelCatalog.byId(LocalModelCatalog.DEFAULT_TTS)!!
        val store = installStub(spec)
        val runtime = LocalTtsRuntime(store)
        val callbackReturnedFalse = AtomicBoolean(false)
        val chunksEmitted = AtomicInteger(0)
        val output = FakeOutput(playDelayMs = 80L)
        val backend = object : LocalTtsBackend {
            override val spec: LocalModelSpec = spec
            override val sampleRate: Int = 24_000
            override val numSpeakers: Int = 1
            override fun synthesize(text: String, speakerId: Int, speed: Float, onChunk: (FloatArray) -> Boolean) {
                repeat(20) {
                    chunksEmitted.incrementAndGet()
                    if (!onChunk(FloatArray(240) { 0.1f })) {
                        callbackReturnedFalse.set(true)
                        return
                    }
                    Thread.sleep(30L)
                }
            }
        }
        val engine = LocalVoiceEngine(store, runtime, output = { output }, backendFactory = { backend })
        val sentences = Channel<String>(capacity = 2).apply { trySend("Long spoken reply."); close() }
        val job = launch { engine.speak(sentences, VoiceRequest()) {} }
        delay(60L)
        job.cancel()
        job.join()
        delay(80L)
        assertTrue(output.closed)
        assertTrue("Expected native callback to stop early", callbackReturnedFalse.get() || chunksEmitted.get() < 20)
        assertFalse(output.playedChunks == 0 && chunksEmitted.get() > 16)
        runtime.release(wait = true)
    }

    @Test
    fun `cancellation unblocks native callback when bounded audio queue is full`() = runBlocking {
        val spec = LocalModelCatalog.byId(LocalModelCatalog.DEFAULT_TTS)!!
        val store = installStub(spec)
        val runtime = LocalTtsRuntime(store)
        val emitted = AtomicInteger(0)
        val callbackStopped = AtomicBoolean(false)
        val output = FakeOutput(playDelayMs = 100L)
        val backend = object : LocalTtsBackend {
            override val spec: LocalModelSpec = spec
            override val sampleRate: Int = 24_000
            override val numSpeakers: Int = 1
            override fun synthesize(text: String, speakerId: Int, speed: Float, onChunk: (FloatArray) -> Boolean) {
                repeat(200) {
                    emitted.incrementAndGet()
                    if (!onChunk(FloatArray(240) { 0.1f })) {
                        callbackStopped.set(true)
                        return
                    }
                }
            }
        }
        val engine = LocalVoiceEngine(store, runtime, output = { output }, backendFactory = { backend })
        val sentences = Channel<String>(capacity = 1).apply { trySend("Bounded callback cancellation."); close() }
        val job = launch { engine.speak(sentences, VoiceRequest()) {} }
        try {
            withTimeout(2_000L) {
                while (emitted.get() < 18) delay(1L)
                job.cancelAndJoin()
            }
            assertTrue("Expected the bounded queue to fill", emitted.get() >= 18)
            assertTrue("Expected native synthesis callback to stop", callbackStopped.get())
            assertTrue(output.closed)
        } finally {
            job.cancel()
            runtime.release(wait = true)
        }
    }

    @Test
    fun `long model handoff pauses playback state honestly`() = runBlocking {
        val spec = LocalModelCatalog.byId(LocalModelCatalog.DEFAULT_TTS)!!
        val store = installStub(spec)
        val runtime = LocalTtsRuntime(store)
        val calls = AtomicInteger(0)
        val output = FakeOutput()
        val backend = object : LocalTtsBackend {
            override val spec: LocalModelSpec = spec
            override val sampleRate: Int = 24_000
            override val numSpeakers: Int = 1
            override fun synthesize(text: String, speakerId: Int, speed: Float, onChunk: (FloatArray) -> Boolean) {
                if (calls.incrementAndGet() == 2) Thread.sleep(250L)
                onChunk(FloatArray(240) { 0.1f })
            }
        }
        val engine = LocalVoiceEngine(store, runtime, output = { output }, backendFactory = { backend })
        val sentences = Channel<String>(capacity = 2).apply {
            trySend("First sentence.")
            trySend("Second sentence after a pause.")
            close()
        }
        val playingStates = mutableListOf<Boolean>()
        engine.speak(sentences, VoiceRequest()) { playingStates += it }
        assertEquals(listOf(true, false, true, false), playingStates)
        runtime.release(wait = true)
    }

    private class FakeOutput(private val playDelayMs: Long = 0L) : VoiceOutput {
        var playedChunks = 0
        var closed = false
        override suspend fun play(pcm: ByteArray, rate: Int) {
            if (playDelayMs > 0L) delay(playDelayMs)
            playedChunks++
        }
        override suspend fun drain() {}
        override fun close() { closed = true }
    }
}
