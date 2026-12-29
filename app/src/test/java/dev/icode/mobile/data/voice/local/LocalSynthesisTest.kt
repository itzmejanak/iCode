package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.voice.speech.ProviderFailed
import dev.icode.mobile.data.voice.speech.SentenceVoice
import dev.icode.mobile.data.voice.speech.VoiceOutput
import dev.icode.mobile.data.voice.speech.VoiceRequest
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.SpeechFailure
import java.io.File
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The voice on this phone (#80), behind the sentence runner every provider's voice uses. */
class LocalSynthesisTest {
    private val tempDir: File = Files.createTempDirectory("local-synthesis-test").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val store = LocalModelStore(tempDir)
    private val made = Collections.synchronizedList(mutableListOf<String>())
    private var synthesize: ((FloatArray) -> Boolean) -> Unit = { onChunk -> onChunk(FloatArray(480) { 0.25f }) }
    private var onPlay: suspend () -> Unit = {}
    private val output = object : VoiceOutput {
        @Volatile var played = 0
        @Volatile var closed = false
        override suspend fun play(pcm: ByteArray, rate: Int) {
            played++
            onPlay()
        }
        override suspend fun drain() = Unit
        override fun close() { closed = true }
    }
    private val voice = SentenceVoice(
        LocalSynthesis(store, scope) { spec ->
            object : LocalTtsBackend {
                override val sampleRate = 24_000
                override val numSpeakers = spec.speakers.size.coerceAtLeast(1)
                override fun synthesize(text: String, speakerId: Int, speed: Float, onChunk: (FloatArray) -> Boolean) {
                    made += "${spec.id} $speakerId $speed: $text"
                    synthesize(onChunk)
                }
            }
        },
    ) { output }

    @After
    fun tearDown() {
        scope.cancel()
        tempDir.deleteRecursively()
    }

    private fun install(id: String) = LocalModelCatalog.byId(id)!!.let { spec ->
        spec.requiredFiles.forEach { File(store.modelDir(spec), it).apply { parentFile?.mkdirs() }.writeText("stub") }
    }

    private suspend fun speak(request: VoiceRequest, vararg said: String) = withTimeout(5_000) {
        voice.speak(Channel<String>(Channel.UNLIMITED).apply { said.forEach { trySend(it) }; close() }, request) {}
    }

    @Test
    fun `each sentence is said as it is spoken, with the voice, model and speed asked for`() = runBlocking {
        install(LocalModelCatalog.KOKORO_EN_TTS)
        val second = LocalModelCatalog.byId(LocalModelCatalog.KOKORO_EN_TTS)!!.speakers[1]
        speak(VoiceRequest(voice = second, model = LocalModelCatalog.KOKORO_EN_TTS, speed = 1.25f), "Version v1.2.0 is ready in 50 ms.", "Battery is at 80%.")
        assertEquals(
            listOf(
                "tts-kokoro-en 1 1.25: Version version 1 point 2 point 0 is ready in 50 milliseconds.",
                "tts-kokoro-en 1 1.25: Battery is at 80 percent.",
            ),
            made.toList(),
        )
        assertEquals(2, output.played)
        assertTrue(output.closed)
    }

    @Test
    fun `with none chosen the one that is here speaks, and one chosen but gone is said to be missing`() = runBlocking {
        install(LocalModelCatalog.KOKORO_EN_TTS)
        speak(VoiceRequest(), "Hello.")
        assertEquals(listOf("tts-kokoro-en 0 1.0: Hello."), made.toList())
        try {
            speak(VoiceRequest(model = LocalModelCatalog.PIPER_TTS), "Hello.")
            fail("It is not downloaded")
        } catch (failed: ProviderFailed) {
            assertEquals(SpeechFailure.NoModel, failed.failure)
        }
    }

    @Test
    fun `a failure after some sound still reaches the session`() = runBlocking {
        install(LocalModelCatalog.PIPER_TTS)
        synthesize = { onChunk ->
            onChunk(FloatArray(240) { 0.1f })
            error("Out of memory")
        }
        val failure = runCatching { speak(VoiceRequest(), "A partial reply.") }.exceptionOrNull()
        assertEquals("Out of memory", failure?.message)
        assertEquals(1, output.played)
        assertTrue(output.closed)
    }

    @Test
    fun `silence is at once, and the native voice stops at its next chunk`() = runBlocking {
        install(LocalModelCatalog.PIPER_TTS)
        val chunks = AtomicInteger()
        synthesize = { onChunk ->
            while (chunks.incrementAndGet() < 10_000 && onChunk(FloatArray(240) { 0.1f })) { /* more */ }
        }
        onPlay = { awaitCancellation() }
        val job = scope.launch { speak(VoiceRequest(), "A long reply.") }
        withTimeout(5_000) {
            // The queue is full: the native side waits to hand over its next chunk.
            while (chunks.get() < 17) delay(5)
            job.cancelAndJoin()
        }
        assertTrue(output.closed)
        delay(100)
        assertTrue("It went on for ${chunks.get()} chunks", chunks.get() < 200)
    }
}
