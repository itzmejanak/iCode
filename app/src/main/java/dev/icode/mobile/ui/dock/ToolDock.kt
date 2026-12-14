package dev.icode.mobile.ui.dock

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.SuggestionFacts
import dev.icode.mobile.domain.ToolSuggestions
import dev.icode.mobile.domain.WorkspaceTool

/**
 * The unified floating hub's open state and deterministic tool suggestions, tracked snapshot by
 * snapshot even while hidden under a sheet.
 */
@Stable
internal class ToolDockState {
    var open by mutableStateOf(false)
        private set
    var suggestions by mutableStateOf(ToolSuggestions())
        private set

    /** Open, any touch outside puts the hub away; closed, nothing. */
    val onOutside: (() -> Unit)? get() = if (open) close else null

    val close = { open = false }

    fun show() {
        open = true
    }

    fun follow(facts: SuggestionFacts, shown: WorkspaceTool?) {
        suggestions = suggestions.next(facts, shown)
    }
}

/** Tracks hub open state and deterministic tool suggestions for the active workspace. */
@Composable
internal fun rememberToolDock(snapshot: ICodeSnapshot, shown: WorkspaceTool?): ToolDockState {
    val dock = remember { ToolDockState() }
    val facts = remember(snapshot) { SuggestionFacts.of(snapshot) }
    LaunchedEffect(facts, shown) { dock.follow(facts, shown) }
    return dock
}

/** The six workspace tools in the compact 3x2 hub grid (most-used row first). */
internal val DOCK_ORDER = listOf(
    WorkspaceTool.Editor,
    WorkspaceTool.Terminal,
    WorkspaceTool.Assistant,
    WorkspaceTool.SourceControl,
    WorkspaceTool.Search,
    WorkspaceTool.Explorer,
)
