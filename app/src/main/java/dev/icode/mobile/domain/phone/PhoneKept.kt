package dev.icode.mobile.domain.phone

/**
 * The texts a batch has written (docs/phone-control-engine.md, W7). A page may empty a field again while
 * the next one is filled, so each is read once more: before a button is tapped, and at the end.
 */
class PhoneKept {
    private class Text(val line: Int, val field: Int, val name: String, val lost: () -> String?)

    private val texts = mutableListOf<Text>()

    /**
     * The [field] with this number, called [name] and told of in [line] of the report, was written. [lost] is
     * what it holds instead, null while it holds its text. What was written in it before is not looked for any more.
     */
    fun wrote(line: Int, field: Int, name: String, lost: () -> String?) {
        texts.removeAll { it.field == field }
        texts += Text(line, field, name, lost)
    }

    /** Why nothing may be tapped now; null when every text is there. */
    fun beforeTap(): String? = texts.firstNotNullOfOrNull { text -> text.lost()?.let { "${text.name} lost its text again, it now holds “${it.take(MAX_TOLD)}”, so nothing was tapped" } }

    /** What a tap does to the fields above it is meant: a form is cleared, or sent. */
    fun tapped() = texts.clear()

    /** Corrects the lines of [report] whose fields did not keep their text, and gives their names. */
    fun atEnd(report: MutableList<String>): List<String> = texts.mapNotNull { text ->
        val now = text.lost() ?: return@mapNotNull null
        report[text.line] = "${text.name}: lost its text again, it now holds “${now.take(MAX_TOLD)}”"
        text.name
    }

    private companion object {
        const val MAX_TOLD = 80
    }
}
