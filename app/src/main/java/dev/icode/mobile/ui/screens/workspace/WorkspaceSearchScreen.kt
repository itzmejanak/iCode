package dev.icode.mobile.ui.screens.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ClearAll
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import dev.icode.mobile.designsystem.BarKeyAlign
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeBarKey
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeFileLine
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeLines
import dev.icode.mobile.designsystem.IcodeLoadingLine
import dev.icode.mobile.designsystem.IcodeSearch
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeSwitch
import dev.icode.mobile.designsystem.IcodeTop
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.KeyChip
import dev.icode.mobile.designsystem.MonoLine
import dev.icode.mobile.domain.ContentSearchState
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.QuickOpenRules
import dev.icode.mobile.domain.SearchEngineState
import dev.icode.mobile.domain.ToolsLayout
import dev.icode.mobile.domain.WorkspaceTool
import dev.icode.mobile.domain.countOf
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.FileTypeIcon
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.LocalWorkspacePreferences
import dev.icode.mobile.ui.parentName
import dev.icode.mobile.ui.syntax.languageOf
import dev.icode.mobile.ui.syntax.rememberSyntax
import kotlinx.coroutines.delay

private const val SEARCH_DEBOUNCE_MILLIS = 250L
private const val PICKED_MATCH_ALPHA = 0.15f

/**
 * Workspace Search in the shared [WorkspaceFrame] (design/v2/workspace/Search Redesign.html):
 * persists query, options, folded files, last opened match, and scroll position while the workspace
 * stays open, with the ignored-files switch off by default.
 */
@Composable
fun WorkspaceSearchScreen(actions: NavigationActions) {
    val state = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val layout = LocalWorkspacePreferences.current.effectiveLayout
    val edgeStart = if (layout.tools == ToolsLayout.Left) IcodeLines.LeadGap else IcodeKit.Edge
    val root = state.activeWorkspaceLocation
    val search = state.contentSearch
    val engine = state.searchEngine

    var query by rememberSaveable(root) { mutableStateOf(search.query) }
    var matchCase by rememberSaveable(root) { mutableStateOf(search.matchCase) }
    var wholeWord by rememberSaveable(root) { mutableStateOf(search.wholeWord) }
    var regex by rememberSaveable(root) { mutableStateOf(search.regex) }
    var ignored by rememberSaveable(root) { mutableStateOf(search.ignored) }
    var folded by rememberSaveable(root) { mutableStateOf(emptyList<String>()) }
    var lastOpenedMatch by rememberSaveable(root) { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    var lastDispatchedKey by remember(root) { mutableStateOf<String?>(null) }

    // Adopt searches launched externally (quick search, editor find bar, word sheet) without racing active typing.
    val externalKey = searchKeyOf(search.query, search.matchCase, search.wholeWord, search.regex, search.ignored)
    LaunchedEffect(externalKey) {
        if (search.query.isNotBlank() && externalKey != lastDispatchedKey) {
            lastDispatchedKey = externalKey
            query = search.query
            matchCase = search.matchCase
            wholeWord = search.wholeWord
            regex = search.regex
            ignored = search.ignored
        }
    }

    LaunchedEffect(query, matchCase, wholeWord, regex, ignored, root) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            val shouldClear = shouldClearWorkspaceSearch(lastDispatchedKey, search)
            lastDispatchedKey = null
            if (shouldClear) {
                gateway.dispatch(ICodeIntent.ClearContentSearch)
            }
        } else if (shouldDispatchWorkspaceSearch(trimmed, matchCase, wholeWord, regex, ignored, search)) {
            delay(SEARCH_DEBOUNCE_MILLIS)
            lastDispatchedKey = searchKeyOf(trimmed, matchCase, wholeWord, regex, ignored)
            gateway.dispatch(ICodeIntent.RunContentSearch(trimmed, matchCase, wholeWord, regex, ignored))
        }
    }

    val resultsAreCurrent = query.isNotBlank() &&
        query.trim() == search.query &&
        matchCase == search.matchCase &&
        wholeWord == search.wholeWord &&
        regex == search.regex &&
        ignored == search.ignored
    val waitingEngine = engine == SearchEngineState.Installing || engine is SearchEngineState.Failed
    val allPaths = remember(search.results) { search.results.map { it.path } }
    val foldedSet = folded.toSet()
    val anyFolded = foldedSet.isNotEmpty()
    val clearSearch = {
        query = ""
        folded = emptyList()
        lastOpenedMatch = null
        lastDispatchedKey = null
        gateway.dispatch(ICodeIntent.ClearContentSearch)
    }

    WorkspaceFrame(
        activeTool = WorkspaceTool.Search,
        actions = actions,
        onBack = { actions.navigate(Route.LauncherHome) },
        head = { back ->
            IcodeTop("Search", back, sub = state.activeWorkspace) {
                if (query.isNotBlank() && !waitingEngine) {
                    IcodeBarKey(Icons.Outlined.ClearAll, "Clear the search", clearSearch, wide = if (allPaths.isNotEmpty()) IcodeLines.Beside else IcodeLines.End, align = if (allPaths.isNotEmpty()) BarKeyAlign.Center else BarKeyAlign.End)
                    if (allPaths.isNotEmpty()) {
                        IcodeBarKey(
                            icon = if (anyFolded) Icons.Outlined.UnfoldMore else Icons.Outlined.UnfoldLess,
                            description = if (anyFolded) "Open all files" else "Close all files",
                            onClick = { folded = if (anyFolded) emptyList() else allPaths },
                            align = BarKeyAlign.End,
                        )
                    }
                }
            }
        },
    ) {
        if (!waitingEngine) {
            Row(
                Modifier.fillMaxWidth().padding(start = edgeStart, end = IcodeKit.Edge, top = IcodeSpacing.Space2, bottom = IcodeSpacing.Space2),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
            ) {
                IcodeSearch(query, { query = it }, "Search", Modifier.weight(1f), literal = true)
                KeyChip("Aa", active = matchCase, description = "Match case", compact = true, onClick = { matchCase = !matchCase })
                KeyChip("ab", active = wholeWord, description = "Whole word", compact = true, onClick = { wholeWord = !wholeWord })
                KeyChip(".*", active = regex, description = "Regular expression", compact = true, onClick = { regex = !regex })
            }
        }
        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                engine == SearchEngineState.Installing -> item(key = "installing") {
                    Column(Modifier.padding(start = edgeStart, end = IcodeKit.Edge, top = IcodeSpacing.Space3, bottom = IcodeSpacing.Space3), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                        Text("Getting the search ready", style = IcodeType.Heading)
                        Text("Only once, installed into Linux.", style = IcodeType.Body.copy(color = IcodeColors.TextSecondary))
                        IcodeLoadingLine(engine.waiting.orEmpty())
                    }
                }
                engine is SearchEngineState.Failed -> item(key = "failed") {
                    Column(Modifier.padding(start = edgeStart, end = IcodeKit.Edge, top = IcodeSpacing.Space3, bottom = IcodeSpacing.Space3), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                        Text("The search could not be set up", style = IcodeType.Heading)
                        Text(engine.reason, style = IcodeType.Body.copy(color = IcodeColors.TextSecondary))
                        IcodeButton("Retry", {
                            if (query.isNotBlank()) gateway.dispatch(ICodeIntent.RunContentSearch(query.trim(), matchCase, wholeWord, regex, ignored))
                            else gateway.dispatch(ICodeIntent.PrepareWorkspaceSearch)
                        })
                    }
                }
                resultsAreCurrent && search.error != null -> item(key = "error") {
                    Column(Modifier.padding(start = edgeStart, end = IcodeKit.Edge, top = IcodeSpacing.Space3, bottom = IcodeSpacing.Space3), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                        Text(search.error.orEmpty(), style = IcodeType.Body.copy(color = IcodeColors.Error))
                        if (regex) IcodeButton("Search for It as Text", { regex = false }, tone = ButtonTone.Other)
                    }
                }
                query.isBlank() -> {
                    item(key = "hint") {
                        Text("Looks into every file of this workspace.", Modifier.padding(start = edgeStart, end = IcodeKit.Edge, top = IcodeSpacing.Space2, bottom = IcodeSpacing.Space2), style = IcodeType.Body.copy(color = IcodeColors.TextSecondary))
                    }
                    item(key = "ignored-switch") { IgnoredFilesRow(ignored, edgeStart) { ignored = it } }
                }
                !resultsAreCurrent -> item(key = "searching") {
                    IcodeLoadingLine("Searching…", Modifier.padding(start = edgeStart, end = IcodeKit.Edge, top = IcodeSpacing.Space2, bottom = IcodeSpacing.Space2))
                }
                search.results.isEmpty() -> {
                    item(key = "empty") {
                        Column(Modifier.padding(start = edgeStart, end = IcodeKit.Edge, top = IcodeSpacing.Space3, bottom = IcodeSpacing.Space2), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
                            Text("Nothing found", style = IcodeType.Heading)
                            val active = listOfNotNull("Aa".takeIf { matchCase }, "ab".takeIf { wholeWord }, ".*".takeIf { regex })
                            if (active.isNotEmpty()) {
                                val verb = if (active.size > 1) "are" else "is"
                                Text("${active.joinToString(" and ")} $verb on.", style = IcodeType.Body.copy(color = IcodeColors.TextSecondary))
                                IcodeButton("Search without", { matchCase = false; wholeWord = false; regex = false }, tone = ButtonTone.Other)
                            } else {
                                Text(if (ignored) "In no file at all." else "Ignored files were left out.", style = IcodeType.Body.copy(color = IcodeColors.TextSecondary))
                            }
                        }
                    }
                    item(key = "ignored-switch") { IgnoredFilesRow(ignored, edgeStart) { ignored = it } }
                }
                else -> {
                    item(key = "summary") {
                        Text(
                            if (search.truncated) "The first 1,000. Type more to narrow it."
                            else "${countOf(search.totalMatches, "result")} in ${countOf(search.results.size, "file")}",
                            Modifier.padding(start = edgeStart, end = IcodeKit.Edge, top = IcodeSpacing.Space2, bottom = IcodeSpacing.Space2),
                            style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary),
                        )
                    }
                    search.results.forEach { result ->
                        val isFolded = result.path in foldedSet
                        item(key = "file:${result.path}") {
                            IcodeFileLine(
                                name = result.name,
                                open = !isFolded,
                                roomy = layout.roomyRows,
                                sub = QuickOpenRules.relativeFolder(result.path, root),
                                end = { Text(result.matches.size.toString(), Modifier.padding(end = IcodeKit.Edge), style = IcodeType.Small.copy(color = IcodeColors.TextMuted)) },
                                onClick = { folded = if (isFolded) folded - result.path else folded + result.path },
                            ) { FileTypeIcon(result.name, folder = false, parent = parentName(result.path)) }
                        }
                        if (!isFolded) {
                            items(result.matches, key = { "${result.path}:${it.lineNumber}:${it.column}" }) { match ->
                                val matchId = "${result.path}:${match.lineNumber}"
                                val picked = lastOpenedMatch == matchId
                                Row(
                                    Modifier.fillMaxWidth()
                                        .background(if (picked) IcodeColors.Accent.copy(alpha = PICKED_MATCH_ALPHA) else Color.Transparent)
                                        .clickable {
                                            lastOpenedMatch = matchId
                                            gateway.dispatch(ICodeIntent.OpenFile(result.path, match.lineNumber, match.column))
                                        }
                                        .padding(start = edgeStart, end = IcodeKit.Edge, top = IcodeSpacing.Space1, bottom = IcodeSpacing.Space1),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3),
                                ) {
                                    MonoLine(match.lineNumber.toString(), color = IcodeColors.TextMuted, style = IcodeType.MonoSmall, maxLines = 1)
                                    MonoLine(rememberSyntax(languageOf(result.name, ""), match.lineText.trim()), Modifier.weight(1f), style = IcodeType.MonoSmall, maxLines = 1)
                                }
                            }
                        }
                    }
                    item(key = "ignored-switch") { IgnoredFilesRow(ignored, edgeStart) { ignored = it } }
                }
            }
        }
    }
}

@Composable
private fun IgnoredFilesRow(ignored: Boolean, edgeStart: Dp, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = IcodeLines.Line)
            .clickable { onChange(!ignored) }
            .padding(start = edgeStart, end = IcodeKit.Edge),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3),
    ) {
        Icon(Icons.Outlined.VisibilityOff, contentDescription = null, tint = IcodeColors.TextSecondary, modifier = Modifier.size(IcodeSizes.IconMd))
        Text("Files Git ignores too", Modifier.weight(1f), style = IcodeType.Body)
        IcodeSwitch(ignored, onChange = onChange)
    }
}

internal fun searchKeyOf(query: String, matchCase: Boolean, wholeWord: Boolean, regex: Boolean, ignored: Boolean): String =
    "${query.trim()}|$matchCase|$wholeWord|$regex|$ignored"

internal fun shouldDispatchWorkspaceSearch(trimmedQuery: String, matchCase: Boolean, wholeWord: Boolean, regex: Boolean, ignored: Boolean, snapshot: ContentSearchState): Boolean =
    trimmedQuery.isNotEmpty() && searchKeyOf(trimmedQuery, matchCase, wholeWord, regex, ignored) !=
        searchKeyOf(snapshot.query, snapshot.matchCase, snapshot.wholeWord, snapshot.regex, snapshot.ignored)

internal fun shouldClearWorkspaceSearch(lastDispatchedKey: String?, snapshot: ContentSearchState): Boolean =
    lastDispatchedKey != null || snapshot.query.isNotEmpty() || snapshot.results.isNotEmpty() || snapshot.error != null
