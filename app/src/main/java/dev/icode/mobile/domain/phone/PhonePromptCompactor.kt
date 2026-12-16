package dev.icode.mobile.domain.phone

import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantResult

/**
 * Sliding-window context hygiene for phone-control transcripts (docs/voice-and-phone-control.md):
 * keeps the most recent [DEFAULT_KEEP_RECENT] screen dumps verbatim so the model can compare
 * before/after state, while collapsing older stale screen trees (whose element numbers are already
 * expired) into crisp one-line headers. Saved chat history is never modified — only the LLM prompt.
 */
object PhonePromptCompactor {
    /** Number of newest screen outputs kept verbatim in model prompts. */
    const val DEFAULT_KEEP_RECENT = 2

    private val SCREEN_HEADER = Regex("""(?m)^Screen (\d+) · (.+)$""")
    private val ELEMENT_LINE = Regex("""(?m)^\[\d+] """)

    /** True when [output] contains a formatted [PhoneReading] screen dump (`Screen N · ...`). */
    fun containsScreen(output: String): Boolean = SCREEN_HEADER.containsMatchIn(output)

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
