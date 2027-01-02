package dev.icode.mobile.ui.editor

import android.content.Context
import android.view.ViewGroup
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import dev.icode.mobile.designsystem.IcodePalette
import dev.icode.mobile.domain.Diagnostic
import dev.icode.mobile.domain.EditorJumpTracker
import dev.icode.mobile.domain.EditorPlace
import dev.icode.mobile.domain.GitDiffHunk
import dev.icode.mobile.domain.LanguageCompletions
import dev.icode.mobile.domain.LanguageHighlights
import dev.icode.mobile.domain.OpenDocument
import dev.icode.mobile.domain.WorkspacePreferences

/** Per-document Sora views preserve recent tabs' undo, caret, scroll and fold state while bounding native editor memory. */
class CodeEditorSessions(
    private val context: Context,
    /** The language servers' semantic tokens, for every editor (docs/editor-and-language-services.md). */
    private val highlights: LanguageHighlights = LanguageHighlights.None,
    private val maxSessions: Int = MAX_LIVE_SESSIONS,
    private val onFontSizePinched: (Int) -> Unit = {},
) {
    private val sessions = LinkedHashMap<String, CodeEditorSession>(maxSessions + 1, 0.75f, true)
    private var preferences = WorkspacePreferences()
    private var palette = IcodePalette.Dark
    private var jumpWorkspace: String? = null
    private var jumpTracker by mutableStateOf(EditorJumpTracker())

    val hasJumpBack: Boolean get() = jumpTracker.hasJumpBack

    fun workspaceIs(location: String?) {
        if (location == jumpWorkspace) return
        jumpWorkspace = location
        jumpTracker = EditorJumpTracker()
    }

    fun activeDocumentIs(location: String?) { jumpTracker = jumpTracker.activeAt(location) }

    fun recordJumpTo(targetLocation: String, targetLineOneBased: Int?) {
        val cursor = jumpTracker.currentLocation?.let { sessions[it]?.editor?.cursor?.left() }
        jumpTracker = jumpTracker.recordJumpTo(targetLocation, targetLineOneBased, cursor?.line ?: 0, cursor?.column ?: 0)
    }

    fun pushJump(place: EditorPlace) { jumpTracker = jumpTracker.push(place) }

    fun popJump(): EditorPlace? = jumpTracker.pop()?.let { (place, next) -> jumpTracker = next; place }

    fun get(location: String): CodeEditorSession {
        val session = sessions.getOrPut(location) {
            CodeEditorSession(context, palette, highlights, onFontSizePinched).also {
                it.applyPreferences(preferences)
                it.applyPalette(palette)
            }
        }
        evictOverflow(keep = location)
        return session
    }

    fun applyPreferences(next: WorkspacePreferences) {
        preferences = next
        sessions.values.forEach { it.applyPreferences(next) }
    }

    fun applyPalette(next: IcodePalette) {
        palette = next
        sessions.values.forEach { it.applyPalette(next) }
    }

    /** A language server started, stopped or changed what it offers. */
    fun languageServersChanged() = sessions.values.forEach { it.languageServersChanged() }

    fun releaseClosed(openLocations: Set<String>) {
        val closed = sessions.keys.filterNot { it in openLocations }
        closed.forEach { location -> sessions.remove(location)?.release() }
        evictOverflow()
    }

    fun releaseAll() {
        sessions.values.forEach { it.release() }
        sessions.clear()
    }

    private fun evictOverflow(keep: String? = null) {
        if (sessions.size <= maxSessions) return
        val victims = sessions.entries
            .filter { (key, value) -> key != keep && value.editor.parent == null }
            .take(sessions.size - maxSessions)
            .map { it.key }
        victims.forEach { key -> sessions.remove(key)?.release() }
    }

    companion object {
        /** Keeps active tabs instant without pinning unbounded Sora views and TextMate grammars in memory. */
        const val MAX_LIVE_SESSIONS = 6
    }
}

@Composable
fun EditorCanvas(
    session: CodeEditorSession,
    document: OpenDocument,
    onTextChanged: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** The file's Git changes, marked in the gutter. */
    changes: List<GitDiffHunk> = emptyList(),
    /** A tap on a marked line: which change; null leaves the gutter as it is. */
    onChangeTapped: ((Int) -> Unit)? = null,
    /** The file's problems, drawn under their text; the same list again draws nothing new. */
    problems: List<Diagnostic> = emptyList(),
    /** The language servers' completions for it. */
    completions: LanguageCompletions = LanguageCompletions.None,
) {
    // AndroidView's factory is not rerun when its parameters change. Keying
    // the host to the session prevents one tab's native View being shown while
    // a different session receives the new document in update.
    key(session) {
        AndroidView(
            factory = {
                // Navigation swaps Compose hosts but retains this editor and its undo history.
                (session.editor.parent as? ViewGroup)?.removeView(session.editor)
                session.editor
            },
            update = { view ->
                check(view === session.editor) { "Editor View and document session diverged" }
                session.bind(document, onTextChanged)
                session.editor.changes = changes
                session.onChangeTapped = onChangeTapped
                session.editor.problems = problems
                val completer = session.editor.completer
                if (completer?.location != document.location || completer.completions !== completions) {
                    session.editor.completer = EditorCompleter(document.location, completions).takeIf { completions !== LanguageCompletions.None }
                }
            },
            modifier = modifier.fillMaxSize(),
        )
    }
}
