package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.assistant.InMemoryPreferences
import dev.icode.mobile.data.voice.live.LiveAudioFrame
import dev.icode.mobile.data.voice.speech.SpeechEvent
import dev.icode.mobile.data.voice.speech.SpeechRequest
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.SpeechFailure
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSpeechEngineTest {
    private val tempDir: File = Files.createTempDirectory("local-speech-engine-test").toFile()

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

    private fun frame(vadProb: Float, value: Float = 0.05f) = LiveAudioFrame(
        samples = FloatArray(512) { value },
        pcm16 = ByteArray(1024),
        rms = value,
        level = 0.5f,
        vadProb = vadProb,
        aecActive = true,
        timestampNs = System.nanoTime(),
    )

    @Test
    fun `missing local model reports honest Unavailable failure without silent fallback`() = runBlocking {
        val store = LocalModelStore(tempDir, InMemoryPreferences())
        val runtime = LocalSpeechRuntime(store)
        val engine = LocalSpeechEngine(store, runtime, frameSource = { flow {} })
        val events = engine.hear(SpeechRequest("en-US"), CompletableDeferred()).toList()
        val failed = events.single() as SpeechEvent.Failed
        assertEquals(SpeechFailure.Unavailable, failed.failure)
        runtime.release(wait = true)
    }

    @Test
    fun `offline engine prepends pre-roll emits partials and ends cleanly after Smart Turn silence`() = runBlocking {
        val spec = LocalModelCatalog.byId(LocalModelCatalog.PARAKEET_EN_STT)!!
        val store = installStub(spec)
        val runtime = LocalSpeechRuntime(store)
        var acceptedSamples = 0
        val backend = object : LocalAsrBackend.Offline {
            override val spec: LocalModelSpec = spec
            override fun transcribe(samples: FloatArray, language: String?): String {
                acceptedSamples = maxOf(acceptedSamples, samples.size)
                return "open chrome."
            }
        }
        val frames = buildList {
            repeat(8) { add(frame(vadProb = 0.9f)) }
            repeat(40) { add(frame(vadProb = 0.05f, value = 0.001f)) }
        }
        val engine = LocalSpeechEngine(
            store = store,
            runtime = runtime,
            frameSource = { flow { frames.forEach { emit(it) } } },
            preRollSupplier = { FloatArray(1024) { 0.02f } },
            asrFactory = { backend },
            smartTurn = { 0.90f },
        )
        val events = engine.hear(SpeechRequest("en-US", model = spec.id), CompletableDeferred()).toList()
        assertTrue("Pre-roll must be prepended to the offline decode", acceptedSamples > 1024)
        assertTrue(events.any { it is SpeechEvent.Words && !it.final && it.text == "open chrome." })
        assertEquals(SpeechEvent.Words("open chrome.", final = true), events.last())
        runtime.release(wait = true)
    }

    @Test
    fun `locale selection requires its Droid model and ignores stale provider model`() = runBlocking {
        val english = LocalModelCatalog.byId(LocalModelCatalog.PARAKEET_EN_STT)!!
        val store = installStub(english)
        val runtime = LocalSpeechRuntime(store)
        val engine = LocalSpeechEngine(store, runtime, frameSource = { flow {} })

        val events = engine.hear(SpeechRequest("de-DE", model = english.id), CompletableDeferred()).toList()
        val failure = events.single() as SpeechEvent.Failed
        assertEquals(SpeechFailure.Unavailable, failure.failure)
        assertTrue(requireNotNull(failure.detail).contains("Parakeet TDT"))
        runtime.release(wait = true)
    }

    @Test
    fun `offline engine filters English filler-only utterances as empty final`() = runBlocking {
        val spec = LocalModelCatalog.byId(LocalModelCatalog.PARAKEET_EN_STT)!!
        val store = installStub(spec)
        val runtime = LocalSpeechRuntime(store)
        val backend = object : LocalAsrBackend.Offline {
            override val spec: LocalModelSpec = spec
            override fun transcribe(samples: FloatArray, language: String?): String = "Hmm."
        }
        val frames = buildList {
            repeat(8) { add(frame(vadProb = 0.9f)) }
            repeat(40) { add(frame(vadProb = 0.05f, value = 0.001f)) }
        }
        val engine = LocalSpeechEngine(
            store = store,
            runtime = runtime,
            frameSource = { flow { frames.forEach { emit(it) } } },
            asrFactory = { backend },
            smartTurn = { 0.95f },
        )
        val events = engine.hear(SpeechRequest("en-US", model = spec.id), CompletableDeferred()).toList()
        assertEquals(SpeechEvent.Words("", final = true), events.last())
        runtime.release(wait = true)
    }
}
