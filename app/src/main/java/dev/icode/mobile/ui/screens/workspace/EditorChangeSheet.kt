package dev.icode.mobile.ui.screens.workspace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeAskList
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeBarKey
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeIcons
import dev.icode.mobile.designsystem.IcodeLines
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.domain.GitDiffHunk
import dev.icode.mobile.domain.LineChangeKind
import dev.icode.mobile.domain.OpenDocument
import dev.icode.mobile.domain.kind
import dev.icode.mobile.ui.GitDiffLineRow
import dev.icode.mobile.ui.syntax.diffSources
import dev.icode.mobile.ui.syntax.languageOf
import dev.icode.mobile.ui.syntax.rememberSyntaxLines

/**
 * One change of the open file against Git's index (design/v2/workspace/Editor Redesign.html):
 * syntax-colored removed/added lines with Revert, Stage, and prev/next navigation.
 */
@Composable
internal fun EditorChangeSheet(
    document: OpenDocument,
    base: String,
    changes: List<GitDiffHunk>,
    index: Int,
    onRevert: (GitDiffHunk) -> Unit,
    onStage: (GitDiffHunk) -> Unit,
    onShow: (index: Int) -> Unit,
    onClose: () -> Unit,
) {
    val change = changes.getOrNull(index) ?: return
    val language = languageOf(document.name, document.text)
    val sources = remember(changes, base, document.text) { diffSources(changes, base, document.text) }
    val colouring = rememberSyntaxLines(language, sources.texts)
    IcodeAskSheet(
        title = "Change ${index + 1} of ${changes.size}",
        words = where(change),
        onClose = onClose,
        face = { KitIcon(IcodeIcons.Branch, IcodeColors.Accent) },
    ) {
        if (changes.size > 1) {
            Row(Modifier.fillMaxWidth().height(IcodeLines.Bar), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                IcodeBarKey(Icons.Outlined.ArrowUpward, "The one before", { onShow(index - 1) }, enabled = index > 0, wide = IcodeLines.Beside)
                IcodeBarKey(Icons.Outlined.ArrowDownward, "The next one", { onShow(index + 1) }, enabled = index < changes.lastIndex, wide = IcodeLines.Beside)
            }
        }
        IcodeAskList {
            change.lines.forEachIndexed { at, line ->
                GitDiffLineRow(
                    line,
                    colouring.line(sources.places.getOrNull(index)?.getOrNull(at), line.text),
                    coloured = language != null,
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
            IcodeButton("Revert", { onRevert(change); onClose() }, Modifier.weight(1f), tone = ButtonTone.Other)
            IcodeButton("Stage", { onStage(change); onClose() }, Modifier.weight(1f))
        }
    }
}

private fun where(change: GitDiffHunk): String {
    val last = change.newStart + change.newCount - 1
    val lines = if (change.newCount == 1) "line ${change.newStart}" else "lines ${change.newStart}–$last"
    return when (change.kind) {
        LineChangeKind.Added -> "New, $lines"
        LineChangeKind.Modified -> "Changed, $lines"
        LineChangeKind.Deleted -> if (change.newStart == 0) "Deleted at start" else "Deleted after line ${change.newStart}"
    }
}
