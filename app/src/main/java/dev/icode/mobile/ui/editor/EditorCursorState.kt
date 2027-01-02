package dev.icode.mobile.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.icode.mobile.domain.EditorIntelligenceRules
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.SelectionChangeEvent

/** Live caret, line count, selection flag, active line text, and identifier under the caret. */
data class EditorCursorSnapshot(
    val line: Int = 0,
    val column: Int = 0,
    val lineCount: Int = 1,
    val hasSelection: Boolean = false,
    val word: String = "",
    val lineText: String = "",
)

/** Subscribes to Sora selection and content events to keep cursor metadata fresh without polling. */
@Composable
fun rememberEditorCursor(session: CodeEditorSession?): EditorCursorSnapshot {
    var cursor by remember(session) { mutableStateOf(session?.readCursorSnapshot() ?: EditorCursorSnapshot()) }
    DisposableEffect(session) {
        if (session == null) return@DisposableEffect onDispose {}
        cursor = session.readCursorSnapshot()
        val editor = session.editor
        val selReceipt = editor.subscribeEvent(SelectionChangeEvent::class.java) { _, _ ->
            cursor = session.readCursorSnapshot()
        }
        val textReceipt = editor.subscribeEvent(ContentChangeEvent::class.java) { _, _ ->
            cursor = session.readCursorSnapshot()
        }
        onDispose {
            selReceipt.unsubscribe()
            textReceipt.unsubscribe()
        }
    }
    return cursor
}

private fun CodeEditorSession.readCursorSnapshot(): EditorCursorSnapshot {
    val content = editor.text
    val lineCount = content.lineCount.coerceAtLeast(1)
    val c = editor.cursor
    val line = c.leftLine.coerceIn(0, lineCount - 1)
    val lineText = content.getLineString(line)
    val col = c.leftColumn.coerceIn(0, lineText.length)
    val selected = c.isSelected
    val word = if (selected && c.leftLine == c.rightLine) {
        val start = c.leftColumn.coerceIn(0, lineText.length)
        val end = c.rightColumn.coerceIn(start, lineText.length)
        lineText.substring(start, end).trim()
    } else {
        EditorIntelligenceRules.wordAt(lineText, col)
    }
    return EditorCursorSnapshot(line, col, lineCount, selected, word, lineText)
}
