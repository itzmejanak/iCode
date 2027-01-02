package dev.icode.mobile.data.language

import dev.icode.mobile.data.assistant.tools.TestRuntime
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.data.workspace.WorkspaceFileSource
import dev.icode.mobile.domain.LanguageFeatureIntent
import dev.icode.mobile.domain.LanguageQuery
import dev.icode.mobile.domain.LanguageResult
import dev.icode.mobile.domain.LanguageServiceConfiguration
import dev.icode.mobile.domain.LineEnding
import dev.icode.mobile.domain.OpenDocument
import dev.icode.mobile.domain.TextEncoding
import dev.icode.mobile.domain.TextPosition
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageAnswersDecisionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runtime = TestRuntime(Files.createTempDirectory("lang-answers").toFile())
    private val stateHolder = ICodeStateHolder()
    private val programs = FakePrograms()
    private val openedPlaces = Collections.synchronizedList(mutableListOf<Triple<String, Int, Int>>())
    private val store = object : LanguageServiceSaves {
        override fun load() = emptyList<LanguageServiceConfiguration>()
        override fun save(services: List<LanguageServiceConfiguration>) = Unit
    }
    private val hosts = LanguageHosts(WorkspaceFileSource(runtime.paths), { _, _ -> }, {}, { 4 to true })
    private val services = LanguageServices(
        store,
        stateHolder,
        scope,
        programs,
        LspUris(runtime.paths),
        { emptyMap() },
        hosts,
        openPlace = { loc, line, col -> openedPlaces += Triple(loc, line, col) },
        activeRoot = { runtime.root.path },
    )
    private val file = File(runtime.root, "main.py").apply { writeText("def foo():\n    pass\n") }

    @After
    fun stop() = scope.cancel()

    private suspend fun until(what: String, condition: () -> Boolean) {
        withTimeout(10_000) { while (!condition()) delay(10) }
        assertTrue(what, condition())
    }

    private suspend fun startOpen() {
        services.start()
        val id = services.save(LanguageServiceConfiguration("", "Python", "pylsp", languages = "python")).getOrThrow().id
        stateHolder.update {
            it.copy(
                activeWorkspaceLocation = runtime.root.path,
                openDocuments = listOf(OpenDocument("main.py", file.path, file.readText(), TextEncoding.Utf8, LineEnding.Lf, false, false)),
            )
        }
        until("ready") { services.pool.ready(id) != null }
    }

    @Test
    fun `single definition auto-opens immediately and clears sheet`() = runBlocking {
        programs.answers["textDocument/definition"] =
            """[{"uri":"file:///workspace/app/main.py","range":{"start":{"line":1,"character":4},"end":{"line":1,"character":8}}}]"""
        startOpen()
        services.handle(LanguageFeatureIntent.Ask(LanguageQuery.Definition, file.path, TextPosition(0, 4)))
        until("opened place") { openedPlaces.isNotEmpty() }
        assertEquals(listOf(Triple(file.path, 2, 4)), openedPlaces)
        until("sheet cleared") { stateHolder.current.languageResult == null }
        assertNull(stateHolder.current.languageResult)
    }

    @Test
    fun `multiple definitions publish a Places sheet without auto-opening`() = runBlocking {
        programs.answers["textDocument/definition"] =
            """[{"uri":"file:///workspace/app/main.py","range":{"start":{"line":0,"character":0},"end":{"line":0,"character":3}}},{"uri":"file:///workspace/app/main.py","range":{"start":{"line":1,"character":4},"end":{"line":1,"character":8}}}]"""
        startOpen()
        services.handle(LanguageFeatureIntent.Ask(LanguageQuery.Definition, file.path, TextPosition(0, 4)))
        until("places shown") { stateHolder.current.languageResult is LanguageResult.Places }
        assertTrue(openedPlaces.isEmpty())
        assertEquals(2, (stateHolder.current.languageResult as LanguageResult.Places).places.size)
    }

    @Test
    fun `empty definition result publishes Failed`() = runBlocking {
        programs.answers["textDocument/definition"] = "[]"
        startOpen()
        services.handle(LanguageFeatureIntent.Ask(LanguageQuery.Definition, file.path, TextPosition(0, 4)))
        until("failed shown") { stateHolder.current.languageResult is LanguageResult.Failed }
        assertTrue(openedPlaces.isEmpty())
    }

    @Test
    fun `single document symbol auto-opens immediately and clears sheet`() = runBlocking {
        val capable = FakePrograms("""{"textDocumentSync":{"openClose":true,"change":2},"documentSymbolProvider":true}""").also {
            it.answers["textDocument/documentSymbol"] =
                """[{"name":"foo","kind":12,"range":{"start":{"line":0,"character":0},"end":{"line":1,"character":8}},"selectionRange":{"start":{"line":0,"character":4},"end":{"line":0,"character":7}}}]"""
        }
        val owner = LanguageServices(
            store,
            stateHolder,
            scope,
            capable,
            LspUris(runtime.paths),
            { emptyMap() },
            hosts,
            openPlace = { loc, line, col -> openedPlaces += Triple(loc, line, col) },
            activeRoot = { runtime.root.path },
        )
        owner.start()
        val id = owner.save(LanguageServiceConfiguration("", "Python", "pylsp", languages = "python")).getOrThrow().id
        stateHolder.update {
            it.copy(
                activeWorkspaceLocation = runtime.root.path,
                openDocuments = listOf(OpenDocument("main.py", file.path, file.readText(), TextEncoding.Utf8, LineEnding.Lf, false, false)),
            )
        }
        until("ready") { owner.pool.ready(id) != null }
        owner.handle(LanguageFeatureIntent.Ask(LanguageQuery.Symbols, file.path, TextPosition(0, 0)))
        until("opened symbol") { openedPlaces.isNotEmpty() }
        assertEquals(listOf(Triple(file.path, 1, 4)), openedPlaces)
        until("sheet cleared") { stateHolder.current.languageResult == null }
        assertNull(stateHolder.current.languageResult)
    }
}
