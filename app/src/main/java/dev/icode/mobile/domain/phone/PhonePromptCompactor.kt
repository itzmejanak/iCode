package dev.icode.mobile.domain.phone

import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantResult

/**
 * Sliding-window context hygiene for phone-control transcripts (docs/voice-and-phone-control.md):
 * keeps the most recent [DEFAULT_KEEP_RECENT] screen dumps verbatim so the model can compare
 * before/after state, while collapsing older stale screen trees into crisp one-line headers.
 * Saved chat history is never modified — only the LLM prompt.
 */
object PhonePromptCompactor {
    /** Number of newest screen outputs kept verbatim in model prompts. */
    const val DEFAULT_KEEP_RECENT = 2

    private val SCREEN_HEADER = Regex("""(?m)^Screen (\d+) · (.+)$""")
    private val ELEMENT_LINE = Regex("""(?m)^\[\d+] """)
    private val SAME_SCREEN = Regex("""(?m)^The screen is the same as screen \d+\.$""")

    /** True when [output] contains a formatted [PhoneReading] screen dump (`Screen N · ...`). */
    fun containsScreen(output: String): Boolean = SCREEN_HEADER.containsMatchIn(output)

    /** True when [output] only says that the screen is the same ([unrepeated]). */
    fun saysSame(output: String): Boolean = SAME_SCREEN.containsMatchIn(output)

    /**
     * [output] with its screen told in one line when it is the very screen of [last], the numbers of its
     * elements included. What stands around the screen stays. A [last] that was shortened is never the same.
     */
    fun unrepeated(output: String, last: String): String {
        val now = SCREEN_HEADER.find(output) ?: return output
        val then = SCREEN_HEADER.find(last) ?: return output
        if (now.shown(output) != then.shown(last)) return output
        val whole = now.range.first until now.groups[2]!!.range.first + now.shown(output).length
        val line = "The screen is the same as screen ${then.groupValues[1]}."
        return if (line.length < whole.count()) output.replaceRange(whole, line) else output
    }

    /** What the screen under this header shows, in [output]: up to the first empty line, and without the screen's number. */
    private fun MatchResult.shown(output: String): String = output.substring(groups[2]!!.range.first).substringBefore("\n\n")

    /**
     * Collapses the screen tree portion of [output] into a single-line header while preserving
     * any preceding action summary or error/notice lines verbatim.
     */
    fun compactOutput(output: String): String {
        val match = SCREEN_HEADER.find(output) ?: return output
        val prefix = output.substring(0, match.range.first).trimEnd()
        val body = output.substring(match.range.first)
        val count = ELEMENT_LINE.findAll(body).count()
        val summaryLine = "Screen ${match.groupValues[1]} · ${match.groupValues[2]} ($count elements — older screen omitted)"
        return if (prefix.isEmpty()) summaryLine else "$prefix\n\n$summaryLine"
    }

    /**
     * Returns [messages] with all but the newest [keepRecent] phone-screen tool results compacted.
     * Non-phone tool outputs and user/assistant messages pass through unchanged.
     */
    fun compactHistory(
        messages: List<AssistantMessage>,
        keepRecent: Int = DEFAULT_KEEP_RECENT,
    ): List<AssistantMessage> {
        val screenPositions = ArrayList<Pair<Int, Int>>()
        messages.forEachIndexed { msgIndex, msg ->
            if (msg is AssistantMessage.Results) {
                msg.results.forEachIndexed { resIndex, res ->
                    if (isPhoneScreenResult(res)) screenPositions += msgIndex to resIndex
                }
            }
        }
        val toCompactCount = screenPositions.size - keepRecent.coerceAtLeast(0)
        if (toCompactCount <= 0) return messages
        val compactSet = screenPositions.take(toCompactCount).toHashSet()
        return messages.mapIndexed { msgIndex, msg ->
            if (msg !is AssistantMessage.Results) return@mapIndexed msg
            var changed = false
            val updated = msg.results.mapIndexed { resIndex, res ->
                if ((msgIndex to resIndex) in compactSet) {
                    val compacted = compactOutput(res.output)
                    if (compacted != res.output) {
                        changed = true
                        res.copy(output = compacted)
                    } else {
                        res
                    }
                } else {
                    res
                }
            }
            if (changed) msg.copy(results = updated) else msg
        }
    }

    private fun isPhoneScreenResult(result: AssistantResult): Boolean =
        result.tool.startsWith("phone_") && containsScreen(result.output)
}
