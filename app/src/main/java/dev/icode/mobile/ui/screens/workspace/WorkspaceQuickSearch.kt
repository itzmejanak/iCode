package dev.icode.mobile.ui.screens.workspace

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeFileLine
import dev.icode.mobile.designsystem.IcodeIcons
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeTopSearch
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.ToolsPlace
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.PaletteCommand
import dev.icode.mobile.domain.PaletteCommands
import dev.icode.mobile.domain.QuickOpenRules
import dev.icode.mobile.domain.TextPosition
import dev.icode.mobile.domain.WorkspaceTool
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.FileTypeIcon
import dev.icode.mobile.ui.LocalCodeEditorSessions
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.LocalWorkspacePreferences
import dev.icode.mobile.ui.parentName
import dev.icode.mobile.ui.runWorkspaceCommand

/**
 * Inline top-line quick search and `>` command runner inside [WorkspaceFrame]
 * (design/v2/workspace/Tree Redesign.html). Reusable by the Editor for `@` symbols and `:line` jumps.
 */
@Composable
internal fun WorkspaceQuickSearch(
    activeTool: WorkspaceTool,
    actions: NavigationActions,
    query: String,
    onQuery: (String) -> Unit,
    onLeave: () -> Unit,
    onNewFile: (() -> Unit)? = null,
    placeholder: String = "File, or > for commands",
    extraEmptyRows: (LazyListScope.() -> Unit)? = null,
    customModeRows: (LazyListScope.(String) -> Boolean)? = null,
    onCustomGo: ((String) -> Boolean)? = null,
) {
    val state = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val editors = LocalCodeEditorSessions.current
    val layout = LocalWorkspacePreferences.current.effectiveLayout
    val place = layout.tools.toPlace()
    val root = state.activeWorkspaceLocation
    val trimmed = query.trim()
    val commandMode = query.trimStart().startsWith(">")
    val commands = remember(state, query, commandMode) {
        if (commandMode) PaletteCommands.search(state, query.trimStart().drop(1)) else emptyList()
    }
    val recentFiles = remember(state.explorer.recent, state.openDocuments, state.fileIndex, root) {
        QuickOpenRules.recentWorkspaceFiles(state.explorer.recent, state.openDocuments, state.fileIndex, root)
    }
    val rankedFiles = remember(state.fileIndex, query, root, commandMode) {
        if (commandMode || trimmed.isEmpty()) null else QuickOpenRules.rankFiles(state.fileIndex, query, root)
    }
    val focus = remember { FocusRequester() }

    LaunchedEffect(state.activeWorkspaceLocation) {
        if (state.activeWorkspaceLocation != null) gateway.dispatch(ICodeIntent.PrepareWorkspaceSearch)
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BackHandler(onBack = onLeave)

    val runCommand: (PaletteCommand) -> Unit = { command ->
        val caret = state.activeDocument?.let { editors.get(it.location).editor.cursor.left() }?.let { TextPosition(it.line, it.column) }
        runWorkspaceCommand(
            command = command,
            snapshot = state,
            dispatch = gateway::dispatch,
            navigate = { route -> onLeave(); actions.navigate(route) },
            close = onLeave,
            caret = caret,
            openPanel = actions.openPanel,
            onNewFile = onNewFile,
            onSwitchToFiles = { onQuery("") },
            inEditor = activeTool == WorkspaceTool.Editor,
        )
    }
    val searchInAllFiles = {
        val search = state.contentSearch
        gateway.dispatch(ICodeIntent.RunContentSearch(trimmed, search.matchCase, search.wholeWord, search.regex, search.ignored))
        onLeave()
        actions.navigate(Route.WorkspaceSearch)
    }
    val openFile: (String) -> Unit = { path ->
        gateway.dispatch(ICodeIntent.OpenFile(path))
        onLeave()
    }
    val runFirst: () -> Unit = {
        when {
            onCustomGo?.invoke(query) == true -> Unit
            commandMode -> commands.firstOrNull { it.available }?.let(runCommand)
            trimmed.isEmpty() -> recentFiles.firstOrNull()?.let { openFile(it.path) }
            rankedFiles != null && rankedFiles.entries.isNotEmpty() -> openFile(rankedFiles.entries.first().path)
            else -> searchInAllFiles()
        }
    }

    WorkspaceFrame(
        activeTool = activeTool,
        actions = actions,
        head = {
            IcodeTopSearch(
                value = query,
                onValueChange = onQuery,
                placeholder = placeholder,
                onLeave = onLeave,
                beside = place == ToolsPlace.Left,
                inputModifier = Modifier.focusRequester(focus),
                onGo = runFirst,
            )
        },
    ) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            when {
                commandMode -> {
                    if (commands.isEmpty()) {
                        item(key = "no-cmd") {
                            Text("No such command", Modifier.padding(IcodeKit.Edge), style = IcodeType.Body.copy(color = IcodeColors.TextMuted))
                        }
                    } else {
                        itemsIndexed(commands, key = { _, cmd -> "cmd:${cmd.id}" }) { index, command ->
                            val icon = when (command.group) {
                                "Git commands" -> IcodeIcons.Branch
                                "Language" -> Icons.Outlined.Code
                                "Tools" -> Icons.Outlined.Terminal
                                else -> Icons.Outlined.Description
                            }
                            IcodeFileLine(
                                name = command.title,
                                picked = index == 0 && command.available,
                                roomy = layout.roomyRows,
                                weak = !command.available,
                                sub = command.unavailableReason.orEmpty(),
                                onClick = { if (command.available) runCommand(command) },
                            ) {
                                Icon(
                                    icon,
                                    contentDescription = null,
                                    tint = if (command.available) IcodeColors.TextSecondary else IcodeColors.TextMuted,
                                    modifier = Modifier.size(IcodeSizes.IconMd),
                                )
                            }
                        }
                    }
                }
                customModeRows?.invoke(this, query) == true -> Unit
                trimmed.isEmpty() -> {
                    item(key = "show-commands") {
                        IcodeFileLine(
                            name = "Show and run commands",
                            roomy = layout.roomyRows,
                            end = {
                                Text(">", Modifier.padding(end = IcodeKit.Edge), style = IcodeType.Small.copy(color = IcodeColors.TextMuted))
                            },
                            onClick = { onQuery(">") },
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconMd))
                        }
                    }
                    extraEmptyRows?.invoke(this)
                    itemsIndexed(recentFiles, key = { _, file -> "recent:${file.path}" }) { index, file ->
                        IcodeFileLine(
                            name = file.name,
                            picked = index == 0,
                            roomy = layout.roomyRows,
                            sub = QuickOpenRules.relativeFolder(file.path, root),
                            onClick = { openFile(file.path) },
                        ) {
                            FileTypeIcon(file.name, folder = false, parent = parentName(file.path))
                        }
                    }
                }
                else -> {
                    val entries = rankedFiles?.entries.orEmpty()
                    if (entries.isEmpty()) {
                        item(key = "no-file") {
                            Text("No file called “$trimmed”", Modifier.padding(IcodeKit.Edge), style = IcodeType.Body.copy(color = IcodeColors.TextMuted))
                        }
                    } else {
                        itemsIndexed(entries, key = { _, file -> "file:${file.path}" }) { index, file ->
                            IcodeFileLine(
                                name = file.name,
                                picked = index == 0,
                                roomy = layout.roomyRows,
                                sub = QuickOpenRules.relativeFolder(file.path, root),
                                onClick = { openFile(file.path) },
                            ) {
                                FileTypeIcon(file.name, folder = false, parent = parentName(file.path))
                            }
                        }
                    }
                    item(key = "search-in-all") {
                        IcodeFileLine(
                            name = "Search “$trimmed” in all files",
                            picked = entries.isEmpty(),
                            roomy = layout.roomyRows,
                            end = { Chevron(Modifier.padding(end = IcodeKit.Edge)) },
                            onClick = searchInAllFiles,
                        ) {
                            Icon(Icons.Outlined.Search, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconMd))
                        }
                    }
                }
            }
        }
    }
}
