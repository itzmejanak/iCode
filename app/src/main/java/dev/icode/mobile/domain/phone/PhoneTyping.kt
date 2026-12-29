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

    fun expected(before: String, text: String, replace: Boolean): String = if (replace) text else before + text

    fun outcome(after: String, before: String, text: String, replace: Boolean): Outcome = when {
        same(after, expected(before, text, replace)) -> Outcome.Arrived
        after == before -> Outcome.Nothing
        !replace && appended(lines(after), lines(before), lines(text).trim()) -> Outcome.Arrived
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

    /** After what was there comes [text], with nothing but spaces and signs beside it. */
    private fun appended(after: String, before: String, text: String): Boolean {
        if (text.isEmpty()) return true
        if (after.length < before.length + text.length) return false
        val tail = after.substring(before.length)
        val at = tail.indexOf(text)
        return at >= 0 && tail.substring(0, at).none(Char::isLetterOrDigit) && tail.substring(at + text.length).none(Char::isLetterOrDigit)
    }

    private fun lines(text: String): String = text.replace("\r\n", "\n").replace('\r', '\n').replace('\u00a0', ' ')

    private fun letters(text: String?): String = text.orEmpty().filter(Char::isLetterOrDigit)

    private const val COMPARED = 24
    private const val SHOWN = 10_000
    private const val TIDIED = 4
}
