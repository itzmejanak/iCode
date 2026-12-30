package dev.icode.mobile.domain.phone

/**
 * How a text gets into a field, and what shows that it did (docs/phone-control-engine.md, 4): one way,
 * chosen by what the field is before anything is written.
 */
object PhoneTyping {
    enum class Way { Direct, Keyboard, Paste }

    enum class Outcome {
        /** The field holds the text. */
        Arrived,

        /** It holds something else than before, and not the text as given: it formats or limits what it takes. */
        Changed,

        /** It holds what it held. */
        Nothing,
    }

    /**
     * A field that takes a text directly gets it so. In a web page only an `<input>` does: a box of several
     * lines may be a rich editor, which looks the same and shows a text set directly that its page never
     * heard of. Those get it by keyboard; where there is none (before Android 13) by pasting.
     */
    fun way(takesText: Boolean, inWeb: Boolean, input: Boolean, keyboard: Boolean): Way = when {
        takesText && (!inWeb || input) -> Way.Direct
        keyboard -> Way.Keyboard
        else -> Way.Paste
    }

    /**
     * Whether the keyboard writes into this field and no other. It must have the focus, and the connection
     * must have been made since ([fresh]) or hold the [field]'s own text. One that holds a text the field
     * does not is another field's, fresh or not.
     */
    fun connected(focused: Boolean, fresh: Boolean, field: String?, connection: String?): Boolean {
        val held = letters(connection)
        if (!focused || (field != null && held.take(COMPARED) !in letters(field))) return false
        return fresh || (field != null && held.isNotEmpty())
    }

    /** What of a field's text a new one takes the place of. */
    sealed interface Into {
        /** All of it. */
        data object All : Into

        /** Nothing: it comes after what is there. */
        data object End : Into

        /** What was selected before iCode came, from [from] up to [to]: as when a person types over it (#94). */
        data class Selection(val from: Int, val to: Int) : Into
    }

    /** Where a text goes that is to [replace] all, or not, in a field whose selection is [start] to [end]; -1 where there is none. */
    fun into(replace: Boolean, start: Int, end: Int): Into = when {
        replace -> Into.All
        start < 0 || end < 0 || start == end -> Into.End
        else -> Into.Selection(minOf(start, end), maxOf(start, end))
    }

    /** What stays before and after the text put [into] a field that holds [before]. */
    private fun around(before: String, into: Into): Pair<String, String> = when (into) {
        Into.All -> "" to ""
        Into.End -> before to ""
        is Into.Selection -> before.take(into.from) to before.drop(into.to)
    }

    /**
     * The part of a text of [length] that the keyboard selects first. [live] is what is selected there now, which
     * counts places as that field does: a rich editor may count them otherwise than its view.
     */
    fun range(into: Into, length: Int, live: IntRange?): IntRange = when (into) {
        Into.All -> 0..length
        Into.End -> length..length
        is Into.Selection -> live?.takeIf { it.first < it.last } ?: (into.from.coerceIn(0, length)..into.to.coerceIn(0, length))
    }

    fun expected(before: String, text: String, into: Into): String = around(before, into).let { (head, tail) -> head + text + tail }

    fun outcome(after: String, before: String, text: String, into: Into): Outcome = when {
        same(after, expected(before, text, into)) -> Outcome.Arrived
        after == before -> Outcome.Nothing
        into != Into.All && between(lines(after), around(before, into), lines(text).trim()) -> Outcome.Arrived
        else -> Outcome.Changed
    }

    /** The same text, however its lines end; what a page adds or drops around it does not count. */
    fun same(one: String, other: String): Boolean = one == other || lines(one).trim() == lines(other).trim()

    /**
     * Whether a field that held [held] still does. One that tidies a value once it is left, `1000` to
     * `1,000.00`, does; one that is empty, or has another field's text behind its own, does not.
     */
    fun kept(held: String, now: String): Boolean {
        if (same(held, now) || (cut(now) && lines(held).startsWith(lines(now)))) return true
        val (was, has) = letters(held) to letters(now)
        return was.isNotEmpty() && has.contains(was, ignoreCase = true) && has.length <= was.length + TIDIED
    }

    /** Whether [shown] may be the beginning of a longer text: Chrome shows the first 10,000 bytes and no more. */
    fun cut(shown: String): Boolean = shown.length in SHOWN / 4..SHOWN && shown.toByteArray().size in SHOWN - 3..SHOWN

    /** Between what stays [around] it comes [text], with nothing but spaces and signs beside it. */
    private fun between(after: String, around: Pair<String, String>, text: String): Boolean {
        val (head, tail) = lines(around.first) to lines(around.second)
        if (after.length < head.length + text.length + tail.length || !after.endsWith(tail)) return false
        if (text.isEmpty()) return true
        val here = after.substring(head.length, after.length - tail.length)
        val at = here.indexOf(text)
        return at >= 0 && here.substring(0, at).none(Char::isLetterOrDigit) && here.substring(at + text.length).none(Char::isLetterOrDigit)
    }

    private fun lines(text: String): String = text.replace("\r\n", "\n").replace('\r', '\n').replace('\u00a0', ' ')

    private fun letters(text: String?): String = text.orEmpty().filter(Char::isLetterOrDigit)

    private const val COMPARED = 24
    private const val SHOWN = 10_000
    private const val TIDIED = 4
}
