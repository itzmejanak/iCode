package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.LocalModelIntent
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store = LocalModelStore(tempDir)
    private val stateHolder = ICodeStateHolder()
    private val events = Collections.synchronizedList(mutableListOf<String>())
    private var install: suspend (LocalModelSpec, (Float?, String) -> Unit) -> Unit = { spec, _ -> stub(spec) }
    private val manager = LocalModelManager(store, LocalSpeechRuntime(store) { ByteArray(0) }, LocalTtsRuntime(store), stateHolder, scope) { spec, progress ->
        events += "install ${spec.id}"
        try {
            install(spec, progress)
        } finally {
            events += "over ${spec.id}"
        }
    }
    private val models get() = stateHolder.current.voice.localModels
    private val english = LocalModelCatalog.byId(LocalModelCatalog.PARAKEET_EN_STT)!!
    private val piper = LocalModelCatalog.byId(LocalModelCatalog.PIPER_TTS)!!
    private val kokoro = LocalModelCatalog.byId(LocalModelCatalog.KOKORO_EN_TTS)!!
    private val turn = LocalModelCatalog.byId(LocalModelCatalog.SMART_TURN_ID)!!

    @After
    fun tearDown() {
        scope.cancel()
        tempDir.deleteRecursively()
    }

    private fun stub(spec: LocalModelSpec) =
        spec.requiredFiles.forEach { File(store.modelDir(spec), it).apply { parentFile?.mkdirs() }.writeText("ok") }

    /** What the manager still has going: a download, a removal. */
    private val going get() = scope.coroutineContext.job.children.count()

    private fun until(what: () -> Boolean) = runBlocking { withTimeout(5_000) { while (!what()) delay(2) } }

    @Test
    fun `a recognizer comes with what it needs, shown as one download, and the others stay`() {
        stub(piper)
        val shown = Collections.synchronizedList(mutableListOf<Float?>())
        install = { spec, progress ->
            progress(0.5f, "Downloading")
            shown += models.downloading?.progress
            assertEquals(english.sizeMb + turn.sizeMb, models.downloading?.totalMb)
            stub(spec)
        }
        manager.handle(LocalModelIntent.Download(english.id))
        until { models.ready(english) && models.downloading == null }
        assertEquals(listOf("install ${turn.id}", "over ${turn.id}", "install ${english.id}", "over ${english.id}"), events.toList())
        assertTrue("One bar that only grows: $shown", shown.filterNotNull().let { it.size == 2 && it[0] < it[1] })
        assertTrue(models.ready(piper))
    }

    @Test
    fun `a download that fails says why, and holds up no other`() {
        install = { spec, _ -> if (spec == piper) throw IOException("No connection") else stub(spec) }
        manager.handle(LocalModelIntent.Download(piper.id))
        until { models.downloads.singleOrNull()?.error != null }
        assertEquals("No connection", models.downloads.single().error)
        assertNull("It does not run any more", models.downloading)
        manager.handle(LocalModelIntent.Download(english.id))
        until { models.ready(english) && models.downloading == null }
        assertEquals("It still says so beside the others", listOf(piper.id), models.downloads.map { it.modelId })
        install = { spec, _ -> stub(spec) }
        manager.handle(LocalModelIntent.Download(piper.id))
        until { models.ready(piper) && models.downloads.isEmpty() }
    }

    @Test
    fun `a second download waits its turn, and begins once the first is over or let go`() {
        val first = CompletableDeferred<Unit>()
        install = { spec, progress ->
            progress(0.2f, "Downloading")
            if (spec == turn) first.await() else awaitCancellation()
        }
        manager.handle(LocalModelIntent.Download(turn.id))
        until { "install ${turn.id}" in events }
        manager.handle(LocalModelIntent.Download(piper.id))
        manager.handle(LocalModelIntent.Download(kokoro.id))
        assertEquals(listOf(turn.id, piper.id, kokoro.id), models.downloads.map { it.modelId })
        assertEquals(turn.id, models.downloading?.modelId)
        assertEquals(listOf("After ${turn.label}"), models.downloads.filter { it.waiting }.map { it.status }.distinct())
        first.complete(Unit)
        until { "install ${piper.id}" in events }
        assertEquals(listOf("install ${turn.id}", "over ${turn.id}", "install ${piper.id}"), events.toList())
        // One that has not begun is let go without a trace; the one coming gives the place to the next.
        manager.handle(LocalModelIntent.CancelDownload(kokoro.id))
        assertEquals(listOf(piper.id), models.downloads.map { it.modelId })
        manager.handle(LocalModelIntent.CancelDownload(piper.id))
        until { "over ${piper.id}" in events }
        assertTrue(models.downloads.isEmpty())
        assertFalse("install ${kokoro.id}" in events)
    }

    @Test
    fun `one that is coming can be removed, and the last recognizer takes Smart Turn with it`() {
        install = { _, _ -> awaitCancellation() }
        manager.handle(LocalModelIntent.Download(piper.id))
        until { "install ${piper.id}" in events }
        manager.handle(LocalModelIntent.Remove(piper.id))
        until { "over ${piper.id}" in events && models.downloading == null && going == 0 }
        listOf(turn, english).forEach(::stub)
        manager.start()
        assertTrue(models.ready(english))
        manager.handle(LocalModelIntent.Remove(english.id))
        until { models.installedIds.isEmpty() }
    }

    @Test
    fun `removing a voice leaves Smart Turn to the recognizer that is coming`() {
        stub(piper)
        val rest = CompletableDeferred<Unit>()
        install = { spec, _ ->
            if (spec == english) rest.await()
            stub(spec)
        }
        manager.handle(LocalModelIntent.Download(english.id))
        until { "install ${english.id}" in events }
        manager.handle(LocalModelIntent.Remove(piper.id))
        until { !store.isInstalled(piper) && going == 1 }
        assertTrue("Smart Turn came with the recognizer", store.isInstalled(turn))
        rest.complete(Unit)
        until { models.ready(english) && models.downloading == null }
    }
}
