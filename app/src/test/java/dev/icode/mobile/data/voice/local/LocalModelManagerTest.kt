package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.assistant.InMemoryPreferences
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.LocalModelIntent
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalModelManagerTest {
    private val tempDir: File = Files.createTempDirectory("local-model-manager-test").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        scope.cancel()
        tempDir.deleteRecursively()
    }

    private fun stubInstalled(store: LocalModelStore, spec: LocalModelSpec) {
        spec.requiredFiles.forEach { rel ->
            File(store.modelDir(spec), rel).apply {
                parentFile?.mkdirs()
                writeText("ok")
            }
        }
    }

    @Test
    fun `only installed TTS models can be selected`() = runBlocking {
        val store = LocalModelStore(tempDir, InMemoryPreferences())
        val stateHolder = ICodeStateHolder()
        val manager = LocalModelManager(
            store = store,
            runtime = LocalSpeechRuntime(store),
            ttsRuntime = LocalTtsRuntime(store),
            stateHolder = stateHolder,
            scope = scope,
            ioDispatcher = Dispatchers.Unconfined,
        )

        manager.handle(LocalModelIntent.SelectTts(LocalModelCatalog.PIPER_COMPACT_TTS))
        assertEquals(LocalModelCatalog.DEFAULT_TTS, store.activeTtsId())

        val piper = LocalModelCatalog.byId(LocalModelCatalog.PIPER_COMPACT_TTS)!!
        stubInstalled(store, piper)

        manager.handle(LocalModelIntent.SelectTts(piper.id))
        assertEquals(piper.id, stateHolder.current.voice.localModels.activeTtsId)
    }

    @Test
    fun `successful language STT install preserves other installed language models`() = runBlocking {
        val store = LocalModelStore(tempDir, InMemoryPreferences())
        val stateHolder = ICodeStateHolder()
        val senseVoice = LocalModelCatalog.byId(LocalModelCatalog.SENSEVOICE_STT)!!
        val qwen = LocalModelCatalog.byId(LocalModelCatalog.QWEN3_ASR_STT)!!
        val parakeet = LocalModelCatalog.byId(LocalModelCatalog.PARAKEET_EN_STT)!!
        val piper = LocalModelCatalog.byId(LocalModelCatalog.PIPER_COMPACT_TTS)!!
        stubInstalled(store, senseVoice)
        stubInstalled(store, qwen)
        stubInstalled(store, piper)
        val manager = LocalModelManager(
            store = store,
            runtime = LocalSpeechRuntime(store),
            ttsRuntime = LocalTtsRuntime(store),
            stateHolder = stateHolder,
            scope = scope,
            ioDispatcher = Dispatchers.Unconfined,
            install = { spec, _ -> stubInstalled(store, spec) },
        )

        manager.handle(LocalModelIntent.Download(parakeet.id))
        withTimeout(2_000L) {
            while (!store.isInstalled(parakeet)) delay(1L)
        }
        assertTrue(store.isInstalled(parakeet))
        assertTrue(store.isInstalled(senseVoice))
        assertTrue(store.isInstalled(qwen))
        assertTrue(store.isInstalled(piper))
    }

    @Test
    fun `starting download B while A runs keeps B active and cancellable`() = runBlocking {
        val startedA = CompletableDeferred<Unit>()
        val startedB = CompletableDeferred<Unit>()
        val cancelledA = CompletableDeferred<Unit>()
        val cancelledB = CompletableDeferred<Unit>()
        val store = LocalModelStore(tempDir, InMemoryPreferences())
        val stateHolder = ICodeStateHolder()
        val jobScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val manager = LocalModelManager(
                store = store,
                runtime = LocalSpeechRuntime(store),
                ttsRuntime = LocalTtsRuntime(store),
                stateHolder = stateHolder,
                scope = jobScope,
                ioDispatcher = Dispatchers.Unconfined,
                install = { spec, progress ->
                    progress(0.2f, "Downloading ${spec.name}…")
                    val started = if (spec.id == LocalModelCatalog.VAD_SILERO_ID) startedA else startedB
                    val cancelled = if (spec.id == LocalModelCatalog.VAD_SILERO_ID) cancelledA else cancelledB
                    started.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled.complete(Unit)
                    }
                },
            )
            manager.handle(LocalModelIntent.Download(LocalModelCatalog.VAD_SILERO_ID))
            startedA.await()
            manager.handle(LocalModelIntent.Download(LocalModelCatalog.SMART_TURN_ID))
            startedB.await()
            cancelledA.await()
            assertEquals(LocalModelCatalog.SMART_TURN_ID, stateHolder.current.voice.localModels.downloading?.modelId)
            manager.handle(LocalModelIntent.CancelDownload)
            cancelledB.await()
            assertNull(stateHolder.current.voice.localModels.downloading)
        } finally {
            jobScope.cancel()
        }
    }

    @Test
    fun `removing a downloading model cancels and joins install before deleting`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val store = LocalModelStore(tempDir, InMemoryPreferences())
        val stateHolder = ICodeStateHolder()
        val jobScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val manager = LocalModelManager(
                store = store,
                runtime = LocalSpeechRuntime(store),
                ttsRuntime = LocalTtsRuntime(store),
                stateHolder = stateHolder,
                scope = jobScope,
                ioDispatcher = Dispatchers.Unconfined,
                install = { _, _ ->
                    started.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled.complete(Unit)
                    }
                },
            )
            manager.handle(LocalModelIntent.Download(LocalModelCatalog.VAD_SILERO_ID))
            started.await()
            manager.handle(LocalModelIntent.Remove(LocalModelCatalog.VAD_SILERO_ID))
            cancelled.await()
            while (stateHolder.current.voice.localModels.downloading != null) delay(1L)
            assertNull(stateHolder.current.voice.localModels.downloading)
            assertEquals(false, store.isInstalled(LocalModelCatalog.byId(LocalModelCatalog.VAD_SILERO_ID)!!))
        } finally {
            jobScope.cancel()
        }
    }
}
