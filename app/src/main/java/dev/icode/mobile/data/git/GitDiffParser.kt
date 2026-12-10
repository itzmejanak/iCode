package dev.icode.mobile.data.git

import dev.icode.mobile.domain.GitDiffHunk
import dev.icode.mobile.domain.GitDiffLine
import dev.icode.mobile.domain.GitDiffLineKind
import dev.icode.mobile.domain.GitFileDiff

/**
 * Parser for Git's unified diff output.
 *
 * Only Git's own patch text is parsed — never a snapshot taken from the editor
 * — so what the diff shows is what Git would commit (PR-GIT-04, US-GIT-003).
 *
 * Old and new line numbers are tracked separately while walking a hunk, which
 * is what lets the gutter show `15 15` for context, `16  -` for a removal and
 * `17  +` for an addition.
 */
internal object GitDiffParser {

    /** Parses a patch that may describe several files, bounding huge patches for responsiveness. */
    fun parse(
        patch: String,
        staged: Boolean = false,
        maxLines: Int = MAX_DIFF_LINES,
        maxChars: Int = MAX_DIFF_CHARS,
        maxLineChars: Int = MAX_LINE_CHARS,
    ): List<GitFileDiff> {
        if (patch.isBlank()) return emptyList()
        val diffs = mutableListOf<GitFileDiff>()
        var path: String? = null
        var oldPath: String? = null
        var binary = false
        var truncated = false
        var fileLines = 0
        var fileChars = 0
        val hunks = mutableListOf<GitDiffHunk>()

        var hunkHeader: String? = null
        var hunkOldStart = 0
        var hunkOldCount = 0
        var hunkNewStart = 0
        var hunkNewCount = 0
        val hunkLines = mutableListOf<GitDiffLine>()
        var oldLine = 0
        var newLine = 0
        var oldRemaining = 0
        var newRemaining = 0

        fun flushHunk() {
            val header = hunkHeader ?: return
            if (hunkLines.isNotEmpty()) {
                hunks += GitDiffHunk(
                    oldStart = hunkOldStart,
                    oldCount = hunkOldCount,
                    newStart = hunkNewStart,
                    newCount = hunkNewCount,
                    header = header,
                    lines = hunkLines.toList(),
                )
            }
            hunkHeader = null
            hunkLines.clear()
            oldRemaining = 0
            newRemaining = 0
        }

        fun flushFile() {
            flushHunk()
            val current = path ?: return
            diffs += GitFileDiff(
                path = current,
                oldPath = oldPath?.takeIf { it != current },
                hunks = hunks.toList(),
                binary = binary,
                staged = staged,
                truncated = truncated,
            )
            path = null
            oldPath = null
            binary = false
            truncated = false
            fileLines = 0
            fileChars = 0
            hunks.clear()
        }

        fun appendLine(kind: GitDiffLineKind, oldNum: Int?, newNum: Int?, raw: String) {
            if (fileLines >= maxLines || (fileLines > 0 && fileChars + raw.length > maxChars)) {
                truncated = true
                return
            }
            val text = if (raw.length > maxLineChars) {
                truncated = true
                raw.take(maxLineChars) + "…"
            } else {
                raw
            }
            hunkLines += GitDiffLine(kind, oldNum, newNum, text)
            fileLines += 1
            fileChars += text.length
        }

        for (line in patch.lineSequence()) {
            when {
                line.startsWith("diff --git ") -> {
                    flushFile()
                    parseDiffHeader(line)?.let { (from, to) ->
                        oldPath = from
                        path = to
                    }
                }
                truncated -> Unit
                line.startsWith("@@") -> {
                    flushHunk()
                    val range = parseHunkHeader(line)
                    if (range != null) {
                        hunkHeader = line
                        hunkOldStart = range.oldStart
                        hunkOldCount = range.oldCount
                        hunkNewStart = range.newStart
                        hunkNewCount = range.newCount
                        oldLine = range.oldStart
                        newLine = range.newStart
                        oldRemaining = range.oldCount
                        newRemaining = range.newCount
                    }
                }
                // Hunk body takes precedence over file headers: a removed `-- comment`
                // renders as `--- comment` and an added `++ count` renders as `+++ count`.
                hunkHeader != null && (oldRemaining > 0 || newRemaining > 0) -> when {
                    line.startsWith("+") -> {
                        appendLine(GitDiffLineKind.Added, null, newLine, line.substring(1))
                        newLine += 1
                        newRemaining -= 1
                    }
                    line.startsWith("-") -> {
                        appendLine(GitDiffLineKind.Removed, oldLine, null, line.substring(1))
                        oldLine += 1
                        oldRemaining -= 1
                    }
                    line.startsWith(" ") -> {
                        appendLine(GitDiffLineKind.Context, oldLine, newLine, line.substring(1))
                        oldLine += 1
                        newLine += 1
                        oldRemaining -= 1
                        newRemaining -= 1
                    }
                    line.startsWith("\\") -> Unit
                    line.isEmpty() -> Unit
                }
                // Rename/copy headers carry the authoritative paths when the
                // quoted form in `diff --git` is ambiguous.
                line.startsWith("--- ") -> stripPrefix(line.removePrefix("--- "))?.let { oldPath = it }
                line.startsWith("+++ ") -> stripPrefix(line.removePrefix("+++ "))?.let { path = it }
                line.startsWith("rename from ") -> oldPath = unquote(line.removePrefix("rename from ").trimEnd('\r', '\t'))
                line.startsWith("rename to ") -> path = unquote(line.removePrefix("rename to ").trimEnd('\r', '\t'))
                line.startsWith("Binary files ") || line.startsWith("GIT binary patch") -> binary = true
            }
        }
        flushFile()
        return diffs
    }

    /** `diff --git a/path b/path`, handling quoted paths and paths containing spaces. */
    private fun parseDiffHeader(line: String): Pair<String, String>? {
        val body = line.removePrefix("diff --git ").trimEnd('\r')
        val (firstRaw, secondRaw) = if (body.startsWith('"')) {
            val close = findClosingQuote(body)
            if (close < 0 || close + 2 >= body.length || body[close + 1] != ' ') return null
            body.substring(0, close + 1) to body.substring(close + 2)
        } else {
            if (!body.startsWith("a/")) return null
            // Git writes ` b/` or ` "b/` between the two paths; use the last match in case a path contains it.
            val separator = body.lastIndexOf(" \"b/").takeIf { it > 0 } ?: body.lastIndexOf(" b/")
            if (separator <= 0) return null
            body.substring(0, separator) to body.substring(separator + 1)
        }
        val from = stripSinglePrefix(unquote(firstRaw), "a/") ?: return null
        val to = stripSinglePrefix(unquote(secondRaw), "b/") ?: return null
        return from to to
    }

    private fun findClosingQuote(value: String): Int {
        var escaped = false
        for (index in 1 until value.length) {
            val ch = value[index]
            if (escaped) {
                escaped = false
            } else if (ch == '\\') {
                escaped = true
            } else if (ch == '"') {
                return index
            }
        }
        return -1
    }

    private fun stripPrefix(value: String): String? {
        val cleaned = value.trimEnd('\r', '\t')
        if (cleaned == "/dev/null") return null
        val unquoted = unquote(cleaned)
        return when {
            unquoted.startsWith("a/") -> unquoted.substring(2)
            unquoted.startsWith("b/") -> unquoted.substring(2)
            else -> unquoted
        }
    }

    private fun stripSinglePrefix(value: String, prefix: String): String? =
        if (value.startsWith(prefix)) value.substring(prefix.length) else null

    /** Git quotes paths containing unusual bytes; the quotes are not part of the path. */
    private fun unquote(value: String): String =
        if (value.length >= 2 && value.startsWith('"') && value.endsWith('"')) {
            buildString(value.length - 2) {
                var i = 1
                val end = value.length - 1
                while (i < end) {
                    val ch = value[i]
                    if (ch == '\\' && i + 1 < end) {
                        when (val next = value[i + 1]) {
                            '"', '\\' -> append(next)
                            't' -> append('\t')
                            'n' -> append('\n')
                            'r' -> append('\r')
                            else -> { append('\\'); append(next) }
                        }
                        i += 2
                    } else {
                        append(ch)
                        i += 1
                    }
                }
            }
        } else {
            value
        }

    private data class HunkRange(val oldStart: Int, val oldCount: Int, val newStart: Int, val newCount: Int)

    /** `@@ -oldStart,oldCount +newStart,newCount @@ optional context` */
    private fun parseHunkHeader(line: String): HunkRange? {
        val match = HUNK_PATTERN.find(line) ?: return null
        val (oldStart, oldCount, newStart, newCount) = match.destructured
        return HunkRange(
            oldStart = oldStart.toIntOrNull() ?: return null,
            // A missing count means exactly one line.
            oldCount = oldCount.toIntOrNull() ?: 1,
            newStart = newStart.toIntOrNull() ?: return null,
            newCount = newCount.toIntOrNull() ?: 1,
        )
    }

    private val HUNK_PATTERN = Regex("""^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@""")

    /** Caps inline diff size so huge generated or minified files never exhaust memory or stall layout. */
    const val MAX_DIFF_LINES = 15_000
    const val MAX_DIFF_CHARS = 1_500_000
    const val MAX_LINE_CHARS = 10_000
}
