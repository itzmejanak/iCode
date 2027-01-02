package dev.icode.mobile.ui.screens.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import dev.icode.mobile.designsystem.BarKeyAlign
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeBarKey
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeLines
import dev.icode.mobile.designsystem.IcodeSearch
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.KeyChip
import dev.icode.mobile.domain.OpenDocument
import dev.icode.mobile.ui.editor.CodeEditorSession
import io.github.rosemoe.sora.event.PublishSearchResultEvent
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.widget.EditorSearcher
import java.util.regex.PatternSyntaxException

/** Inline find-and-replace bar over the active Sora document (design/v2/workspace/Editor Redesign.html). */
@Composable
internal fun EditorFindBar(
    session: CodeEditorSession,
    document: OpenDocument,
    initialQuery: String,
    onSearchAllFiles: (query: String, matchCase: Boolean, wholeWord: Boolean, regex: Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val editor = session.editor
    val searcher = editor.searcher
    var query by rememberSaveable(document.location, initialQuery) { mutableStateOf(initialQuery) }
    var replacement by rememberSaveable(document.location) { mutableStateOf("") }
    var showReplace by rememberSaveable(document.location) { mutableStateOf(false) }
    var matchCase by rememberSaveable(document.location) { mutableStateOf(false) }
    var wholeWord by rememberSaveable(document.location) { mutableStateOf(false) }
    var regex by rememberSaveable(document.location) { mutableStateOf(false) }
    var matchCount by rememberSaveable(document.location) { mutableIntStateOf(0) }
    var currentIndex by rememberSaveable(document.location) { mutableIntStateOf(-1) }
    var searching by rememberSaveable(document.location) { mutableStateOf(false) }
    var searchError by rememberSaveable(document.location) { mutableStateOf<String?>(null) }
    var selectFirst by rememberSaveable(document.location) { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { focus.requestFocus() }

    DisposableEffect(session, document.location) {
        val resultsReceipt = editor.subscribeEvent(PublishSearchResultEvent::class.java) { _, _ ->
            searching = false
            matchCount = if (searcher.hasQuery()) searcher.matchedPositionCount else 0
            if (selectFirst && matchCount > 0) {
                selectFirst = false
                val restore = focused
                searcher.gotoNext()
                if (restore) focus.requestFocus()
            }
            currentIndex = if (searcher.hasQuery()) searcher.currentMatchedPositionIndex else -1
        }
        val selectionReceipt = editor.subscribeEvent(SelectionChangeEvent::class.java) { _, _ ->
            currentIndex = if (searcher.hasQuery()) searcher.currentMatchedPositionIndex else -1
        }
        onDispose {
            resultsReceipt.unsubscribe()
            selectionReceipt.unsubscribe()
            searcher.stopSearch()
        }
    }

    LaunchedEffect(document.location, query, matchCase, wholeWord, regex) {
        matchCount = 0
        currentIndex = -1
        searchError = null
        if (query.isEmpty()) {
            searching = false
            selectFirst = false
            searcher.stopSearch()
        } else {
            val type = when {
                regex -> EditorSearcher.SearchOptions.TYPE_REGULAR_EXPRESSION
                wholeWord -> EditorSearcher.SearchOptions.TYPE_WHOLE_WORD
                else -> EditorSearcher.SearchOptions.TYPE_NORMAL
            }
            val pattern = if (regex && wholeWord) "\\b(?:$query)\\b" else query
            try {
                searching = true
                selectFirst = true
                searcher.setCyclicJumping(true)
                searcher.setEnsureOccurrenceVisible(true)
                searcher.search(pattern, EditorSearcher.SearchOptions(type, !matchCase))
            } catch (error: PatternSyntaxException) {
                searching = false
                selectFirst = false
                searchError = error.description ?: "This pattern has no end"
                searcher.stopSearch()
            }
        }
    }

    val canReplace = !document.readOnly && matchCount > 0 && searchError == null && !searching
    val statusText = when {
        searchError != null -> searchError.orEmpty()
        query.isEmpty() -> ""
        document.readOnly && showReplace -> "This file is read only"
        searching -> "…"
        matchCount == 0 -> "Not in this file"
        else -> "${(currentIndex + 1).coerceAtLeast(1)} of $matchCount"
    }

    Column(
        Modifier.fillMaxWidth().background(IcodeColors.Surface).padding(bottom = IcodeSpacing.Space2),
        verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
    ) {
        Row(Modifier.fillMaxWidth().height(IcodeLines.Bar), verticalAlignment = Alignment.CenterVertically) {
            IcodeBarKey(
                icon = if (showReplace) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                description = if (showReplace) "Without replacing" else "Replace too",
                onClick = { showReplace = !showReplace },
                wide = IcodeLines.Beside,
            )
            IcodeSearch(
                value = query,
                onValueChange = { query = it },
                placeholder = "Find",
                modifier = Modifier.weight(1f),
                inputModifier = Modifier.focusRequester(focus).onFocusChanged { focused = it.isFocused },
            )
            IcodeBarKey(
                Icons.Outlined.ArrowUpward,
                "The one before",
                onClick = {
                    val restore = focused
                    searcher.gotoPrevious()
                    if (restore) focus.requestFocus()
                },
                wide = IcodeLines.Beside,
                enabled = matchCount > 0,
            )
            IcodeBarKey(
                Icons.Outlined.ArrowDownward,
                "The next one",
                onClick = {
                    val restore = focused
                    searcher.gotoNext()
                    if (restore) focus.requestFocus()
                },
                wide = IcodeLines.Beside,
                enabled = matchCount > 0,
            )
            IcodeBarKey(Icons.Outlined.Close, "Close", onClose, align = BarKeyAlign.End)
        }
        if (showReplace) {
            Row(
                Modifier.fillMaxWidth().padding(start = IcodeLines.Beside, end = IcodeSpacing.Gutter),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
            ) {
                IcodeSearch(
                    value = replacement,
                    onValueChange = { replacement = it },
                    placeholder = "Replace with",
                    modifier = Modifier.weight(1f),
                )
                IcodeButton(
                    "Replace",
                    onClick = {
                        if (!searcher.isMatchedPositionSelected()) searcher.gotoNext()
                        searcher.replaceCurrentMatch(replacement)
                        selectFirst = true
                    },
                    tone = ButtonTone.Other,
                    mini = true,
                    enabled = canReplace,
                )
                IcodeButton(
                    "All",
                    onClick = { searcher.replaceAll(replacement) },
                    tone = ButtonTone.Other,
                    mini = true,
                    enabled = canReplace,
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = IcodeSpacing.Gutter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2),
        ) {
            Text(
                statusText,
                Modifier.weight(1f),
                style = IcodeType.Small.copy(color = if (searchError != null) IcodeColors.Error else IcodeColors.TextSecondary),
                maxLines = 1,
            )
            if (query.isNotEmpty() && searchError == null) {
                IcodeButton(
                    "In all files",
                    onClick = { onSearchAllFiles(query, matchCase, wholeWord, regex) },
                    tone = ButtonTone.Quiet,
                    mini = true,
                )
            }
            KeyChip("Aa", active = matchCase, description = "Match case", compact = true, onClick = { matchCase = !matchCase })
            KeyChip("ab", active = wholeWord, description = "Whole word", compact = true, onClick = { wholeWord = !wholeWord })
            KeyChip(".*", active = regex, description = "Regular expression", compact = true, onClick = { regex = !regex })
        }
    }
}
