package dev.icode.mobile.domain

/**
 * A file change as its step shows it: the lines [LineChanges] counted, in hunks with their line
 * numbers on each side, bounded so a chat stays small and a phone draws it without stalling.
 */
data class AssistantDiff(
    val hunks: List<GitDiffHunk>,
    /** More lines, hunks or characters were changed than are kept here. */
    val truncated: Boolean = false,
    /** False when only old and new text were known, so the lines' real file numbers are unknown. */
    val numbered: Boolean = true,
) {
    companion object {
        const val MAX_HUNKS = 80
        const val MAX_LINES = 300
        const val MAX_CHARS = 24_000
        const val MAX_LINE_CHARS = 240

        /** From [before] — null for a file that did not exist — to [after]; null when nothing changed. */
        fun between(before: String?, after: String): AssistantDiff? = of(LineChanges.hunks(before, after))

        /**
         * [hunks] bounded to [MAX_HUNKS], [MAX_LINES], [MAX_CHARS] and [MAX_LINE_CHARS], keeping the
         * first changes whole and marking the result [truncated] when the end was cut. Hunk counts
         * are those of the lines kept, with context lines counted on both sides, and headers say them.
         * [numbered] is false when the hunks came from old and new text alone and their line numbers
         * are only relative to the snippet. Null when [hunks] holds no lines.
         */
        fun of(hunks: List<GitDiffHunk>, numbered: Boolean = true): AssistantDiff? {
            val kept = mutableListOf<GitDiffHunk>()
            var truncated = false
            var linesKept = 0
            var charsKept = 0
            var stop = false
            for (hunk in hunks) {
                if (stop) {
                    truncated = true
                    break
                }
                if (hunk.lines.isEmpty()) continue
                if (kept.size >= MAX_HUNKS) {
                    truncated = true
                    break
                }
                val lines = mutableListOf<GitDiffLine>()
                var oldCount = 0
                var newCount = 0
                for (line in hunk.lines) {
                    val text = if (line.text.length > MAX_LINE_CHARS) {
                        truncated = true
                        line.text.take(MAX_LINE_CHARS) + "…"
                    } else {
                        line.text
                    }
                    if (linesKept >= MAX_LINES || (linesKept > 0 && charsKept + text.length > MAX_CHARS)) {
                        truncated = true
                        stop = true
                        break
                    }
                    lines += line.copy(text = text)
                    linesKept++
                    charsKept += text.length
                    when (line.kind) {
                        GitDiffLineKind.Added -> newCount++
                        GitDiffLineKind.Removed -> oldCount++
                        GitDiffLineKind.Context -> {
                            oldCount++
                            newCount++
                        }
                    }
                }
                if (lines.isNotEmpty()) {
                    kept += hunk.copy(
                        oldCount = oldCount,
                        newCount = newCount,
                        header = header(hunk.oldStart, oldCount, hunk.newStart, newCount, hunk.header),
                        lines = lines,
                    )
                }
            }
            return kept.takeIf { it.isNotEmpty() }?.let { AssistantDiff(it, truncated, numbered) }
        }

        /** The hunk header for kept ranges, keeping any section name the original carried after its `@@`. */
        private fun header(oldStart: Int, oldCount: Int, newStart: Int, newCount: Int, original: String): String {
            val close = original.indexOf("@@", 2)
            val suffix = if (close >= 0) original.substring(close + 2) else ""
            return "@@ -${range(oldStart, oldCount)} +${range(newStart, newCount)} @@$suffix"
        }

        /** As Git writes a range: a count of one is left out. */
        private fun range(start: Int, count: Int) = if (count == 1) "$start" else "$start,$count"
    }
}
