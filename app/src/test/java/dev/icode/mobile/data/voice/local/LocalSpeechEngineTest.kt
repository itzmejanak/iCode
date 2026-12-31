package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.voice.live.LiveAudioFrame
import dev.icode.mobile.data.voice.speech.SpeechEvent
import dev.icode.mobile.data.voice.speech.SpeechRequest
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.SpeechFailure
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalSpeechEngineTest {
    private val tempDir: File = Files.createTempDirectory("local-speech-engine-test").toFile()
    private val store = LocalModelStore(tempDir)
    private val asked = mutableListOf<String>()
    private var words = "open chrome."
    private var frames: Flow<LiveAudioFrame> =
        (List(20) { 0.95f } + List(100) { 0.02f }).map { LiveAudioFrame(FloatArray(512), 0.05f, 0.5f, it, aecActive = true, timestampNs = 0L) }.asFlow()

    private val engine = LocalSpeechEngine(
        store = store,
        frames = { lead ->
            asked += "frames lead=$lead"
            frames
        },
        backend = { spec, language ->
            asked += "${spec.id} $language"
            object : LocalAsrBackend {
                override fun transcribe(samples: FloatArray) = words
            }
        },
        smartTurn = { 0.95f },
        phoneLanguage = { "en-US" },
    )

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun install(id: String) = LocalModelCatalog.byId(id)!!.also(::installStub)

    private fun installStub(spec: LocalModelSpec) = spec.requiredFiles.forEach { File(store.modelDir(spec), it).apply { parentFile?.mkdirs() }.writeText("stub") }

    private fun hear(request: SpeechRequest) = runBlocking { engine.hear(request, CompletableDeferred()).toList() }

    private fun failure(request: SpeechRequest) = (hear(request).single() as SpeechEvent.Failed).failure

    @Test
    fun `each language is heard by the recognizer that knows it, and told which it is`() {
        listOf(LocalModelCatalog.ENGLISH_STT, LocalModelCatalog.PARAKEET_EN_STT, LocalModelCatalog.PARAKEET_V3_STT).forEach(::install)
        assertEquals(SpeechEvent.Words("open chrome.", final = true), hear(SpeechRequest(null, lead = true)).last())
        hear(SpeechRequest("de-DE"))
        hear(SpeechRequest(null, model = LocalModelCatalog.PARAKEET_EN_STT))
        assertEquals(
            listOf(
                "${LocalModelCatalog.ENGLISH_STT} en-US", "frames lead=true",
                "${LocalModelCatalog.PARAKEET_V3_STT} de-DE", "frames lead=false",
                "${LocalModelCatalog.PARAKEET_EN_STT} en-US", "frames lead=false",
            ),
            asked,
        )
    }

    @Test
    fun `without its model it says so, and does not listen`() {
        install(LocalModelCatalog.PARAKEET_EN_STT)
        assertEquals("German has another recognizer", SpeechFailure.NoModel, failure(SpeechRequest("de-DE")))
        assertEquals("None knows this one", SpeechFailure.Language, failure(SpeechRequest("xx")))
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `an English hum is nothing said`() {
        install(LocalModelCatalog.PARAKEET_EN_STT)
        words = "Hmm."
        assertEquals(SpeechEvent.Words("", final = true), hear(SpeechRequest("en-US")).last())
    }

    @Test
    fun `a microphone that fails is the microphone's failure`() {
        install(LocalModelCatalog.PARAKEET_EN_STT)
        frames = flow { throw IOException("busy") }
        assertEquals(SpeechFailure.Microphone, failure(SpeechRequest("en-US")))
    }
}
