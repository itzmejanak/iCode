package dev.icode.mobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.DiffBand
import dev.icode.mobile.designsystem.DiffKind
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.AssistantDiff
import dev.icode.mobile.ui.syntax.diffSources
import dev.icode.mobile.ui.syntax.languageOf
import dev.icode.mobile.ui.syntax.rememberSyntaxLines

/**
 * A file change's bounded diff: each hunk's header and its lines with old/new gutters, added
 * green and removed red, coloured as [file]'s language when one is known (docs/assistant-and-mcp.md).
 * A patch that spans several files names each before its hunks; a diff known only from old and new
 * text has no real file line numbers, so its gutters and hunk headers are hidden.
 */
@Composable
internal fun AssistantDiffRows(diff: AssistantDiff, file: String?, modifier: Modifier = Modifier) {
    val language = remember(diff, file) {
        file?.let { path ->
            val sample = diff.hunks.firstNotNullOfOrNull { hunk ->
                hunk.lines.firstOrNull { it.newLine == 1 }?.text
                    ?: hunk.lines.firstOrNull { it.newLine != null }?.text
            }.orEmpty()
            languageOf(path.substringAfterLast('/'), sample)
        }
    }
    val sources = remember(diff) { diffSources(diff.hunks) }
    val colouring = rememberSyntaxLines(language, sources.texts)
    val multiFile = remember(diff) { diff.hunks.mapNotNull { it.path }.distinct().size > 1 }
    SelectionContainer {
        Column(modifier) {
            diff.hunks.forEachIndexed { hunkAt, hunk ->
                val path = hunk.path
                val previousPath = diff.hunks.getOrNull(hunkAt - 1)?.path
                if (multiFile && path != null && (hunkAt == 0 || path != previousPath)) {
                    DiffBand(path, DiffKind.Separator)
                }
                if (diff.numbered) {
                    DiffBand(hunk.header, DiffKind.Separator)
                } else if (hunkAt > 0) {
                    DiffBand("…", DiffKind.Separator)
                }
                hunk.lines.forEachIndexed { lineAt, line ->
                    val place = sources.places.getOrNull(hunkAt)?.getOrNull(lineAt)
                    GitDiffLineRow(
                        line,
                        colouring.line(place, line.text),
                        coloured = language != null,
                        showNumbers = diff.numbered,
                    )
                }
            }
            if (diff.truncated) {
                Text(
                    "Diff shortened to fit this chat.",
                    style = IcodeType.Caption.copy(color = IcodeColors.TextMuted),
                    modifier = Modifier.padding(top = IcodeSpacing.Space1, start = IcodeSpacing.Space3),
                )
            }
        }
    }
}
