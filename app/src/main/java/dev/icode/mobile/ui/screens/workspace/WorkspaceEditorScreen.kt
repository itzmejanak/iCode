package dev.icode.mobile.ui.screens.workspace

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.BarKeyAlign
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeBarGit
import dev.icode.mobile.designsystem.IcodeBarItem
import dev.icode.mobile.designsystem.IcodeBarKey
import dev.icode.mobile.designsystem.IcodeBarProblems
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeCorner
import dev.icode.mobile.designsystem.IcodeFileLine
import dev.icode.mobile.designsystem.IcodeIcons
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeLines
import dev.icode.mobile.designsystem.IcodeMarkKey
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeStatusBar
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.MonoLine
import dev.icode.mobile.domain.BusyAction
import dev.icode.mobile.domain.DiagnosticRules
import dev.icode.mobile.domain.EditorIntelligenceRules
import dev.icode.mobile.domain.EditorPlace
import dev.icode.mobile.domain.FileTypes
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.LanguageAction
import dev.icode.mobile.domain.LanguageFeatureIntent
import dev.icode.mobile.domain.LanguageFeatureRules
import dev.icode.mobile.domain.LanguagePlace
import dev.icode.mobile.domain.LanguageQuery
import dev.icode.mobile.domain.LineDiff
import dev.icode.mobile.domain.QuickOpenRules
import dev.icode.mobile.domain.Severity
import dev.icode.mobile.domain.StageLineChange
import dev.icode.mobile.domain.TextPosition
import dev.icode.mobile.domain.WorkspaceTool
import dev.icode.mobile.domain.busySubjects
import dev.icode.mobile.domain.countOf
import dev.icode.mobile.domain.isBusy
import dev.icode.mobile.domain.markdown.MarkdownPlace
import dev.icode.mobile.domain.markedLine
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.navigation.ToolPanelTab
import dev.icode.mobile.ui.LocalCodeEditorSessions
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.LocalWorkspacePreferences
import dev.icode.mobile.ui.LocalWorkspacePreferencesRepository
import dev.icode.mobile.ui.LocalWorkspaceSignals
import dev.icode.mobile.ui.editor.EditorCanvas
import dev.icode.mobile.ui.editor.rememberEditorCursor
import dev.icode.mobile.ui.markdown.MarkdownPreview
import dev.icode.mobile.ui.screens.settings.rememberSettingSaver

/** Editor in the shared [WorkspaceFrame] (design/v2/workspace/Editor Redesign.html). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkspaceEditorScreen(actions: NavigationActions) {
    val state = LocalICodeSnapshot.current
    val gateway = LocalICodeGateway.current
    val preferences = LocalWorkspacePreferences.current
    val layout = preferences.effectiveLayout
    val editorPreferences = preferences.editor
    val saver = rememberSettingSaver(preferences, "Could not save setting")
    val repository = LocalWorkspacePreferencesRepository.current
    val editorSessions = LocalCodeEditorSessions.current
    val signals = LocalWorkspaceSignals.current
    val document = state.activeDocument ?: return
    val session = editorSessions.get(document.location)
    SideEffect { editorSessions.activeDocumentIs(document.location) }
    val cursor = rememberEditorCursor(session)
    val isMarkdown = FileTypes.of(document.name) == FileTypes.Markdown
    var markdownPreview by rememberSaveable(document.location) { mutableStateOf(false) }
    var handledReveal by rememberSaveable(document.location) { mutableIntStateOf(0) }
    LaunchedEffect(session.revealVersion) {
        if (session.revealVersion > handledReveal) { markdownPreview = false; handledReveal = session.revealVersion }
    }
    var findBarOpen by rememberSaveable(document.location) { mutableStateOf(false) }
    var findSeed by rememberSaveable(document.location) { mutableStateOf("") }
    var quickSearchOpen by rememberSaveable(document.location) { mutableStateOf(false) }
    var quickQuery by rememberSaveable(document.location) { mutableStateOf("") }
    var docSymbols by remember(document.location) { mutableStateOf<List<LanguagePlace>>(emptyList()) }
    var symbolsLoading by remember(document.location) { mutableStateOf(false) }
    var problemsPanelOpen by rememberSaveable { mutableStateOf(false) }
    var changeIndex by rememberSaveable(document.location) { mutableStateOf<Int?>(null) }
    var tabSheet by rememberSaveable { mutableStateOf<String?>(null) }
    var fileMenuOpen by rememberSaveable { mutableStateOf(false) }
    var wordSheetOpen by rememberSaveable { mutableStateOf(false) }
    var layoutSheetOpen by rememberSaveable { mutableStateOf(false) }
    var pendingClose by rememberSaveable { mutableStateOf<String?>(null) }
    var closeOthers by rememberSaveable { mutableStateOf<String?>(null) }
    var lineFixes by remember(document.location, cursor.line) { mutableStateOf<List<LanguageAction>>(emptyList()) }

    val lineChanges = state.lineChanges[document.location]
    val changes = lineChanges?.changes.orEmpty()
    val shownChange = changeIndex?.takeIf { changes.isNotEmpty() }?.coerceAtMost(changes.lastIndex)
    val fileProblems = remember(state.diagnostics, state.languageDiagnostics, document.location) {
        DiagnosticRules.forFile(state.problems, state.activeWorkspaceLocation, document.location)
    }
    val lineProblem = remember(fileProblems, cursor.line) {
        fileProblems.firstOrNull { it.range?.let { r -> cursor.line in r.start.line..r.end.line } == true }
    }
    val offered = remember(state.languageServices, document.location, document.text) {
        LanguageFeatureRules.offered(state, document.location)
    }
    val canCodeAction = LanguageQuery.CodeActions.capability in offered && !document.readOnly
    val canSymbols = LanguageQuery.Symbols.capability in offered
    val recordJump = { editorSessions.pushJump(EditorPlace(document.location, cursor.line, cursor.column)) }
    val relPath = QuickOpenRules.relativeFolder(document.location, state.activeWorkspaceLocation).let { if (it.isEmpty()) document.name else "$it/${document.name}" }
    val askAssistantWith: (String) -> Unit = { prompt ->
        gateway.dispatch(ICodeIntent.PrefillAssistant(prompt))
        actions.navigate(Route.Assistant)
    }
    val askLsp: (LanguageQuery) -> Unit = { query ->
        gateway.dispatch(LanguageFeatureIntent.Ask(query, document.location, TextPosition(cursor.line, cursor.column)))
    }
    val startNewFile = { signals.pendingNewFile = true; actions.navigate(Route.WorkspaceExplorer) }
    val closeTab: (String) -> Unit = { loc ->
        if (state.openDocuments.any { it.location == loc && it.dirty }) pendingClose = loc
        else gateway.dispatch(ICodeIntent.CloseDocument(loc))
    }
    val goBack: () -> Unit = {
        val back = editorSessions.popJump()
        if (back != null) gateway.dispatch(ICodeIntent.OpenFile(back.location, back.line + 1, back.column))
        else actions.navigate(Route.WorkspaceExplorer)
    }

    LaunchedEffect(document.location, cursor.line, lineProblem, canCodeAction) {
        lineFixes = if (lineProblem != null && canCodeAction) gateway.languageCompletions.lineCodeActions(document.location, cursor.line) else emptyList()
    }
    LaunchedEffect(quickSearchOpen, quickQuery.trimStart().startsWith("@"), document.location, canSymbols) {
        if (quickSearchOpen && quickQuery.trimStart().startsWith("@") && canSymbols) {
            symbolsLoading = true
            docSymbols = runCatching { gateway.languageCompletions.documentSymbols(document.location) }.getOrDefault(emptyList())
            symbolsLoading = false
        }
    }

    if (quickSearchOpen) {
        val leave = { quickSearchOpen = false; quickQuery = "" }
        WorkspaceQuickSearch(
            activeTool = WorkspaceTool.Editor,
            actions = actions,
            query = quickQuery,
            onQuery = { quickQuery = it },
            onLeave = leave,
            onNewFile = startNewFile,
            placeholder = "File, @ symbol, : line, or > command",
            extraEmptyRows = {
                item(key = "go-sym") { IcodeFileLine("Go to a symbol in ${document.name}", { quickQuery = "@" }, roomy = layout.roomyRows, end = { Text("@", Modifier.padding(end = IcodeKit.Edge), style = IcodeType.Small.copy(color = IcodeColors.TextMuted)) }) { Icon(Icons.Outlined.Code, null, Modifier.size(IcodeSizes.IconMd), tint = IcodeColors.TextSecondary) } }
                item(key = "go-line") { IcodeFileLine("Go to a line", { quickQuery = ":" }, roomy = layout.roomyRows, end = { Text(":", Modifier.padding(end = IcodeKit.Edge), style = IcodeType.Small.copy(color = IcodeColors.TextMuted)) }) { Icon(Icons.Outlined.Tag, null, Modifier.size(IcodeSizes.IconMd), tint = IcodeColors.TextSecondary) } }
            },
            customModeRows = { q ->
                when {
                    q.trimStart().startsWith("@") -> {
                        val needle = q.trimStart().drop(1).trim().lowercase()
                        val matches = docSymbols.filter { needle.isEmpty() || it.preview.lowercase().contains(needle) }
                        if (matches.isEmpty()) item(key = "no-sym") { Text(if (symbolsLoading) "Reading symbols…" else if (canSymbols) "No such symbol" else "This file has none", Modifier.padding(IcodeKit.Edge), style = IcodeType.Body.copy(color = IcodeColors.TextMuted)) }
                        else itemsIndexed(matches, key = { i, s -> "sym:$i:${s.preview}" }) { idx, sym ->
                            IcodeFileLine(sym.preview, { leave(); gateway.dispatch(ICodeIntent.OpenFile(sym.location.ifEmpty { document.location }, sym.range.start.line + 1, sym.range.start.column)) }, picked = idx == 0, roomy = layout.roomyRows, end = { Text("Ln ${sym.range.start.line + 1}", Modifier.padding(end = IcodeKit.Edge), style = IcodeType.Small.copy(color = IcodeColors.TextMuted)) }) { Icon(Icons.Outlined.Code, null, Modifier.size(IcodeSizes.IconMd), tint = IcodeColors.TextSecondary) }
                        }
                        true
                    }
                    q.trimStart().startsWith(":") -> {
                        val target = EditorIntelligenceRules.parseGoToLine(q, cursor.lineCount)
                        item(key = "go-line-row") {
                            if (target == null) Text("You are in line ${cursor.line + 1} of ${cursor.lineCount}", Modifier.padding(IcodeKit.Edge), style = IcodeType.Body.copy(color = IcodeColors.TextMuted))
                            else IcodeFileLine("Go to line ${target.line}", { if (target.line - 1 != cursor.line) recordJump(); leave(); session.revealAt(target.line, 0) }, picked = true, roomy = layout.roomyRows, sub = if (target.clampedToEnd) "The last one" else "") { Icon(Icons.Outlined.Tag, null, Modifier.size(IcodeSizes.IconMd), tint = IcodeColors.TextSecondary) }
                        }
                        true
                    }
                    else -> false
                }
            },
            onCustomGo = { q ->
                when {
                    q.trimStart().startsWith("@") -> { docSymbols.firstOrNull { it.preview.lowercase().contains(q.trimStart().drop(1).trim().lowercase()) }?.let { leave(); gateway.dispatch(ICodeIntent.OpenFile(it.location.ifEmpty { document.location }, it.range.start.line + 1, it.range.start.column)) }; true }
                    q.trimStart().startsWith(":") -> { EditorIntelligenceRules.parseGoToLine(q, cursor.lineCount)?.let { if (it.line - 1 != cursor.line) recordJump(); leave(); session.revealAt(it.line, 0) }; true }
                    else -> false
                }
            },
        )
        return
    }

    val typing = WindowInsets.isImeVisible && !document.readOnly && !(markdownPreview && isMarkdown)
    BackHandler(enabled = findBarOpen || problemsPanelOpen || editorSessions.hasJumpBack) {
        when { findBarOpen -> findBarOpen = false; problemsPanelOpen -> problemsPanelOpen = false; else -> goBack() }
    }
    WorkspaceFrame(
        activeTool = WorkspaceTool.Editor,
        actions = actions,
        onBack = goBack,
        showTools = layout.toolsBesideCode && !typing,
        showStatusBar = !typing,
        newsOverride = if (typing) ({}) else null,
        head = { back ->
            DocumentTabStrip(
                documents = state.openDocuments,
                selectedLocation = document.location,
                onSelect = { gateway.dispatch(ICodeIntent.SelectDocument(it)) },
                onReorder = { moving, target -> gateway.dispatch(ICodeIntent.ReorderDocument(moving, target)) },
                onClose = closeTab,
                onPress = { tabSheet = it },
                closing = state.busySubjects(BusyAction.CloseTab),
                back = back,
                end = {
                    if (isMarkdown) IcodeBarKey(if (markdownPreview) Icons.Outlined.Code else Icons.Outlined.Visibility, if (markdownPreview) "Show the text" else "Show the preview", { markdownPreview = !markdownPreview }, wide = IcodeLines.Beside)
                    IcodeBarKey(Icons.Outlined.Search, "Find in this file", { findSeed = cursor.word; findBarOpen = !findBarOpen; markdownPreview = false }, wide = IcodeLines.Beside, tint = if (findBarOpen) IcodeColors.Accent else IcodeColors.TextSecondary)
                    IcodeBarKey(Icons.Outlined.MoreVert, "More for this file", { fileMenuOpen = true }, align = BarKeyAlign.End)
                },
            )
        },
        barOverride = if (typing && !findBarOpen && editorPreferences.keys.isNotEmpty()) { { EditorKeyRow(editorPreferences.keys, { session.press(it) }, document.dirty, document.readOnly, onSave = { gateway.dispatch(ICodeIntent.SaveDocument(document.location)) }) } } else null,
        statusBarOverride = {
            val errors = state.problems.count { it.severity == Severity.Error }
            val warnings = state.problems.count { it.severity == Severity.Warning }
            val saveBusy = state.isBusy(BusyAction.SaveDocument, document.location)
            IcodeStatusBar(end = {
                if (document.readOnly) IcodeBarItem("Read only", "Read only", {}, icon = Icons.Outlined.Lock, enabled = false)
                else IcodeCorner("Save", Icons.Outlined.Save, { gateway.dispatch(ICodeIntent.SaveDocument(document.location)) }, enabled = document.dirty, busy = saveBusy)
            }) {
                IcodeMarkKey(if (state.runtime.needsUser) "Linux needs you" else "Linux", { actions.navigate(if (state.runtimeHealthy) Route.SettingsRuntime else Route.RuntimeInstalling) }, ready = !state.runtime.needsUser)
                if (changes.isNotEmpty()) IcodeBarItem(changes.size.toString(), countOf(changes.size, "change"), { val idx = LineDiff.nextChange(changes, cursor.line) ?: 0; changeIndex = idx; session.revealAt(changes[idx].markedLine + 1, 0) }, icon = IcodeIcons.Branch)
                IcodeBarProblems(errors, warnings) { problemsPanelOpen = !problemsPanelOpen }
                IcodeBarKey(Icons.Outlined.Terminal, "Terminal", { actions.openPanel(ToolPanelTab.Terminal) }, wide = IcodeLines.Beside)
                if (!markdownPreview) IcodeBarItem("Ln ${cursor.line + 1}", "Go to a line", { quickQuery = ":"; quickSearchOpen = true })
            }
        },
    ) {
        if (findBarOpen) EditorFindBar(session, document, findSeed, { q, mc, ww, rx -> gateway.dispatch(ICodeIntent.RunContentSearch(q, mc, ww, rx, state.contentSearch.ignored)); findBarOpen = false; actions.navigate(Route.WorkspaceSearch) }, { findBarOpen = false })
        if (markdownPreview && isMarkdown) MarkdownPreview(document.text, MarkdownPlace.ofFile(document.location, state.activeWorkspaceLocation), editorPreferences.fontSizeSp, Modifier.weight(1f))
        else EditorCanvas(session, document, { gateway.dispatch(ICodeIntent.UpdateDocumentText(document.location, it)) }, Modifier.weight(1f).background(IcodeColors.BackgroundDeep).padding(top = IcodeSpacing.Space1), changes, { changeIndex = it }, fileProblems, gateway.languageCompletions)
        session.coloringError?.let { MonoLine(it, color = IcodeColors.Amber, style = IcodeType.MonoSmall) }
        if (cursor.hasSelection && cursor.word.isNotEmpty() && !findBarOpen && !markdownPreview) {
            Row(Modifier.fillMaxWidth().background(IcodeColors.SurfaceTrack).padding(horizontal = IcodeKit.Edge, vertical = IcodeSpacing.Space1), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(cursor.word, style = IcodeType.Small.copy(color = IcodeColors.TextPrimary), maxLines = 1)
                IcodeButton("Actions", { wordSheetOpen = true }, tone = ButtonTone.Other, mini = true)
            }
        }
        lineProblem?.takeIf { !problemsPanelOpen && !findBarOpen && !markdownPreview }?.let { problem ->
            EditorLineProblemBar(problem, lineFixes.isNotEmpty(), { askLsp(LanguageQuery.CodeActions) }) { askAssistantWith(EditorIntelligenceRules.assistantPromptForProblem(relPath, cursor.line + 1, problem, cursor.lineText)) }
        }
        if (problemsPanelOpen) EditorProblemsPanel(actions, { d -> state.activeWorkspaceLocation?.let { root -> problemsPanelOpen = false; gateway.dispatch(ICodeIntent.OpenFile("$root/${d.file}", d.range?.start?.let { it.line + 1 }, d.range?.start?.column)) } }, { problemsPanelOpen = false })
    }

    if (shownChange != null && lineChanges != null) EditorChangeSheet(document, lineChanges.base, changes, shownChange, { session.revert(it, lineChanges.base) }, { gateway.dispatch(StageLineChange(document.location, it)) }, { idx -> changes.getOrNull(idx)?.let { changeIndex = idx; session.revealAt(it.markedLine + 1, 0) } }, { changeIndex = null })
    state.openDocuments.firstOrNull { it.location == tabSheet }?.let { tab ->
        TabSheet(tab, state.openDocuments, { gateway.dispatch(ICodeIntent.SaveDocument(tab.location)) }, { closeTab(tab.location) }, { if (state.openDocuments.any { it.location != tab.location && it.dirty }) closeOthers = tab.location else gateway.dispatch(ICodeIntent.CloseOtherDocuments(tab.location)) }, { gateway.dispatch(ICodeIntent.CloseSavedDocuments) }, { actions.navigate(Route.WorkspaceExplorer) }, { tabSheet = null })
    }
    if (fileMenuOpen) EditorFileMenuSheet(document, cursor.word, changes.size, LanguageQuery.Format.capability in offered, editorPreferences.wordWrap, layout.summary(preferences.layoutOverride != null), { quickQuery = ""; quickSearchOpen = true }, { quickQuery = "@"; quickSearchOpen = true }, { quickQuery = ":"; quickSearchOpen = true }, { wordSheetOpen = true }, { changeIndex = 0 }, { askLsp(LanguageQuery.Format) }, { checked -> saver.save { repository.setWordWrap(checked) } }, startNewFile, { layoutSheetOpen = true }, { actions.navigate(Route.SettingsEditor) }, { quickQuery = ">"; quickSearchOpen = true }, { fileMenuOpen = false })
    if (wordSheetOpen) EditorWordSheet(cursor.word, cursor.line, document.readOnly, offered, askLsp, { findSeed = cursor.word; findBarOpen = true; markdownPreview = false }, { gateway.dispatch(ICodeIntent.RunContentSearch(cursor.word, false, true, false, state.contentSearch.ignored)); actions.navigate(Route.WorkspaceSearch) }, { askAssistantWith(EditorIntelligenceRules.assistantPromptForWord(relPath, cursor.line + 1, cursor.word, cursor.lineText)) }, { actions.navigate(Route.SettingsLanguages) }, { wordSheetOpen = false })
    state.openDocuments.firstOrNull { it.location == pendingClose && it.dirty }?.let { doc -> CloseUnsavedSheet("Save ${doc.name}?", "What you wrote is lost if you don't.", { gateway.dispatch(ICodeIntent.CloseDocument(doc.location, saveChanges = true)); pendingClose = null }, { gateway.dispatch(ICodeIntent.CloseDocument(doc.location, saveChanges = false)); pendingClose = null }, { pendingClose = null }) }
    closeOthers?.let { keep -> CloseUnsavedSheet("Close other tabs?", "${countOf(state.openDocuments.count { it.location != keep && it.dirty }, "other file has", "other files have")} unsaved changes.", { gateway.dispatch(ICodeIntent.CloseOtherDocuments(keep, saveChanges = true)); closeOthers = null }, { gateway.dispatch(ICodeIntent.CloseOtherDocuments(keep, saveChanges = false)); closeOthers = null }, { closeOthers = null }) }
    if (layoutSheetOpen) WorkspaceLayoutSheet { layoutSheetOpen = false }
    state.languageResult?.let { LanguageResultSheet(it, { p -> gateway.dispatch(ICodeIntent.OpenFile(p.location, p.range.start.line + 1, p.range.start.column)) }, { askAssistantWith(lineProblem?.let { p -> EditorIntelligenceRules.assistantPromptForProblem(relPath, cursor.line + 1, p, cursor.lineText) } ?: EditorIntelligenceRules.assistantPromptForWord(relPath, cursor.line + 1, cursor.word, cursor.lineText)) }, { actions.navigate(Route.SettingsLanguages) }) }
}
