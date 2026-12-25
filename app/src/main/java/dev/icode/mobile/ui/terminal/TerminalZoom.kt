package dev.icode.mobile.ui.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.icode.mobile.domain.TerminalZoomRules
import dev.icode.mobile.ui.LocalWorkspacePreferences
import dev.icode.mobile.ui.LocalWorkspacePreferencesRepository
import kotlinx.coroutines.launch

/**
 * Shared persistent pinch-zoom state for every terminal surface (Terminal tab, Terminal Output
 * Sheet, and Assistant Step live/replayed terminals — Issue #74). Updates visually at once and
 * persists straight to `terminal_font_size_sp` so all terminal views stay in sync across sessions.
 */
internal class TerminalZoomState(
    val fontScale: Float,
    val onScale: (Float) -> Unit,
)

@Composable
internal fun rememberTerminalZoom(): TerminalZoomState {
    val settings = LocalWorkspacePreferences.current.terminal
    val repository = LocalWorkspacePreferencesRepository.current
    val scope = rememberCoroutineScope()
    var liveSp by remember { mutableIntStateOf(settings.fontSizeSp) }
    LaunchedEffect(settings.fontSizeSp) { liveSp = settings.fontSizeSp }
    return TerminalZoomState(
        fontScale = liveSp.toFloat() / settings.fontSizeSp.toFloat(),
        onScale = { factor ->
            val next = TerminalZoomRules.stepFontSizeSp(liveSp, factor)
            if (next != liveSp) {
                liveSp = next
                scope.launch { repository.setTerminalFontSize(next) }
            }
        },
    )
}
