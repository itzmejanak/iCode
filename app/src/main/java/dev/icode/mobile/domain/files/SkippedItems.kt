package dev.icode.mobile.domain.files

import dev.icode.mobile.domain.countOf

/**
 * Entries an import, copy, or archive unpack left behind (design/v2/entry/Import and Clone Redesign.html):
 * up to [MAX_LISTED] named items, the exact [total] count, and why they stayed out.
 */
data class SkippedItems(
    val reason: String,
    val items: List<String>,
    val total: Int = items.size,
    /** What each of them is: "link" where they all are. */
    val kind: String = "item",
) {
    /** How many more were skipped beyond [items]. */
    val more: Int get() = (total - items.size).coerceAtLeast(0)

    /** Short line for the news bar and sheet title: "2 links stayed out". */
    fun summary(): String = "${countOf(total, kind)} stayed out"

    /** Why, under the title: of one, or of many. */
    fun why(): String = ONE[reason].takeIf { total == 1 } ?: reason

    /** Plain-text listing for Copy the List. */
    fun asText(): String = buildString {
        items.forEach { appendLine(it) }
        if (more > 0) append("…and $more more")
    }.trimEnd()

    companion object {
        const val MAX_LISTED = 200

        /** What is left out on phone storage: a link, or a name that differs from another only in case. */
        const val NOT_ON_THE_PHONE = "Phone storage cannot hold them"

        /** What is left out of a workspace: a link that leads to elsewhere. */
        const val LINKS_OUT = "They point outside of it"

        /** The same, said of a single one. */
        private val ONE = mapOf(NOT_ON_THE_PHONE to "Phone storage cannot hold it", LINKS_OUT to "It points outside of it")

        fun of(reason: String, items: List<String>, total: Int = items.size): SkippedItems? =
            if (total <= 0) null else SkippedItems(reason, items.take(MAX_LISTED), total)

        fun merge(all: List<SkippedItems>): SkippedItems? {
            if (all.isEmpty()) return null
            val reason = all.map { it.reason }.distinct().joinToString("; ")
            val total = all.sumOf { it.total }
            val listed = all.flatMap { it.items }.take(MAX_LISTED)
            return SkippedItems(reason, listed, total, all.map { it.kind }.distinct().singleOrNull() ?: "item")
        }
    }
}
