package dev.icode.mobile.ui.screens.tools

import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.LanguageFeatureIntent
import dev.icode.mobile.domain.LanguageQuery
import dev.icode.mobile.domain.PaletteCommand
import dev.icode.mobile.domain.PaletteCommandId
import dev.icode.mobile.domain.PaletteCommands
import dev.icode.mobile.domain.TextPosition
import dev.icode.mobile.domain.paletteReadySnapshot
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.runWorkspaceCommand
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
            runWorkspaceCommand(command, snapshot, { calls += it }, { calls += it }, { calls += "back" })
            assertEquals(listOf(expectedIntent, Route.PullFetchProgress), calls)
        }
    }

    @Test fun saveUsesActiveDocumentAndReturnsWithoutOpeningAnotherFile() {
        val calls = mutableListOf<Any>()
        val command = PaletteCommands.search(snapshot, "").first { it.id == PaletteCommandId.SaveCurrent }
        runWorkspaceCommand(command, snapshot, { calls += it }, { calls += it }, { calls += "back" })
        assertEquals(listOf(ICodeIntent.SaveDocument(snapshot.activeDocument!!.location), "back"), calls)
    }

    @Test fun commitOpensMessageFormAndUnavailableCommandDoesNothing() {
        val calls = mutableListOf<Any>()
        val commit = PaletteCommands.search(snapshot, "").first { it.id == PaletteCommandId.CommitStaged }
        runWorkspaceCommand(commit, snapshot, { calls += it }, { calls += it }, { calls += "back" })
        assertEquals(listOf(Route.SourceControl), calls)
        calls.clear()
        val unavailable = PaletteCommands.search(snapshot.copy(gitRepository = null), "").first { it.id == PaletteCommandId.PushBranch }
        runWorkspaceCommand(unavailable, snapshot, { calls += it }, { calls += it }, { calls += "back" })
        assertTrue(calls.isEmpty())
    }

    @Test fun aLanguageCommandAsksAtTheCaretAndReturnsToTheEditor() {
        val calls = mutableListOf<Any>()
        val command = PaletteCommand(PaletteCommandId.LanguageDefinition, "Language", "Go to Definition", "")
        runWorkspaceCommand(command, snapshot, { calls += it }, { calls += it }, { calls += "back" }, TextPosition(3, 4))
        assertEquals(
            listOf(LanguageFeatureIntent.Ask(LanguageQuery.Definition, snapshot.activeDocument!!.location, TextPosition(3, 4)), "back"),
            calls,
        )
    }

    @Test fun aLanguageCommandOutsideTheEditorNavigatesToTheEditor() {
        val calls = mutableListOf<Any>()
        val command = PaletteCommand(PaletteCommandId.LanguageDefinition, "Language", "Go to Definition", "")
        runWorkspaceCommand(command, snapshot, { calls += it }, { calls += it }, { calls += "close" }, TextPosition(3, 4), inEditor = false)
        assertEquals(
            listOf(LanguageFeatureIntent.Ask(LanguageQuery.Definition, snapshot.activeDocument!!.location, TextPosition(3, 4)), Route.WorkspaceEditor),
            calls,
        )
    }

    @Test fun quickSearchCallbacksHandleNewFileTerminalRunTaskAndSwitchToFiles() {
        val calls = mutableListOf<Any>()
        val all = PaletteCommands.search(snapshot, "")
        fun run(id: PaletteCommandId) = runWorkspaceCommand(
            command = all.first { it.id == id },
            snapshot = snapshot,
            dispatch = { calls += it },
            navigate = { calls += it },
            close = { calls += "close" },
            openPanel = { calls += "panel:$it" },
            onNewFile = { calls += "newFile" },
            onSwitchToFiles = { calls += "switchFiles" },
        )
        run(PaletteCommandId.NewFile)
        run(PaletteCommandId.OpenTerminal)
        run(PaletteCommandId.RunTask)
        run(PaletteCommandId.CheckoutBranch)
        run(PaletteCommandId.QuickOpen)
        assertEquals(
            listOf("close", "newFile", "close", "panel:Terminal", "close", "panel:Run", Route.BranchSelector, "switchFiles"),
            calls,
        )
    }

    @Test fun quickOpenFallbackNavigatesToExplorer() {
        val calls = mutableListOf<Any>()
        val command = PaletteCommands.search(snapshot, "").first { it.id == PaletteCommandId.QuickOpen }
        runWorkspaceCommand(command, snapshot, { calls += it }, { calls += it }, { calls += "close" })
        assertEquals(listOf(Route.WorkspaceExplorer), calls)
    }
}
