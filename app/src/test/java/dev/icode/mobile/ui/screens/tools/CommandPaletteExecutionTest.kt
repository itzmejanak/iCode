package dev.icode.mobile.ui.screens.tools

import dev.icode.mobile.domain.PaletteCommandId
import dev.icode.mobile.domain.PaletteCommands
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.paletteReadySnapshot
import dev.icode.mobile.navigation.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandPaletteExecutionTest {
    private val snapshot = paletteReadySnapshot

    @Test fun pushAndPullRunTheirOwnIntentThenOpenProgress() {
        for ((id, expectedIntent) in listOf(
            PaletteCommandId.PushBranch to ICodeIntent.PushRemote(),
            PaletteCommandId.PullBranch to ICodeIntent.PullRemote(),
        )) {
            val calls = mutableListOf<Any>()
            val command = PaletteCommands.search(snapshot, "").first { it.id == id }
            runPaletteCommand(command, snapshot, { calls += it }, { calls += it }, { calls += "back" })
            assertEquals(listOf(expectedIntent, Route.PullFetchProgress), calls)
        }
    }

    @Test fun saveUsesActiveDocumentAndReturnsWithoutOpeningAnotherFile() {
        val calls = mutableListOf<Any>()
        val command = PaletteCommands.search(snapshot, "").first { it.id == PaletteCommandId.SaveCurrent }
        runPaletteCommand(command, snapshot, { calls += it }, { calls += it }, { calls += "back" })
        assertEquals(listOf(ICodeIntent.SaveDocument(snapshot.activeDocument!!.location), "back"), calls)
    }

    @Test fun commitOpensMessageFormAndUnavailableCommandDoesNothing() {
        val calls = mutableListOf<Any>()
        val commit = PaletteCommands.search(snapshot, "").first { it.id == PaletteCommandId.CommitStaged }
        runPaletteCommand(commit, snapshot, { calls += it }, { calls += it }, { calls += "back" })
        assertEquals(listOf(Route.SourceControl), calls)
        calls.clear()
        val unavailable = PaletteCommands.search(snapshot.copy(gitRepository = null), "").first { it.id == PaletteCommandId.PushBranch }
        runPaletteCommand(unavailable, snapshot, { calls += it }, { calls += it }, { calls += "back" })
        assertTrue(calls.isEmpty())
    }

    @Test fun aLanguageCommandAsksAtTheCaretAndReturnsToTheEditor() {
        val calls = mutableListOf<Any>()
        val command = dev.icode.mobile.domain.PaletteCommand(PaletteCommandId.LanguageDefinition, "Language", "Go to Definition", "")
        runPaletteCommand(command, snapshot, { calls += it }, { calls += it }, { calls += "back" }, dev.icode.mobile.domain.TextPosition(3, 4))
        assertEquals(
            listOf(dev.icode.mobile.domain.LanguageFeatureIntent.Ask(dev.icode.mobile.domain.LanguageQuery.Definition, snapshot.activeDocument!!.location, dev.icode.mobile.domain.TextPosition(3, 4)), "back"),
            calls,
        )
    }
}
