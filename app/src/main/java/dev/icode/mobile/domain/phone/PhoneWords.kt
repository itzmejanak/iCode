package dev.icode.mobile.domain.phone

/**
 * A control told by the words it says (docs/phone-control-engine.md, N5), as one of a screen that is still to
 * come has no number yet. Only the one that says just these words is meant. What comes near is told and never
 * taken, as it may be another control.
 */
object PhoneWords {
    /**
     * The controls of [screen] that say [words] and take one of the acts in [by]: the one that is meant, several that
     * say the same, or none. With none in [by] it is only read: a field first, or else whatever has the words in it.
     */
    fun meant(words: String, screen: PhoneScreen, by: Set<PhoneAbility>): List<PhoneElement> {
        if (by.isEmpty()) meant(words, screen, setOf(PhoneAbility.Type)).ifEmpty { null }?.let { return it }
        val all = screen.above + screen.elements + screen.below
        val able = able(all, by)
        val wanted = plain(words)
        val ways = sequenceOf<(PhoneElement) -> Boolean>(
            { plain(it.label) == wanted },
            { element -> parts(element).any { it == wanted } },
            { element -> PhoneAbility.Type in by && wanted in questions(element, all) },
            { element -> PhoneAbility.Type in by && alone(element, able) && holds(element.label, wanted) },
            { element -> by.isEmpty() && holds(element.label, wanted) },
        )
        val found = ways.map(able::filter).firstOrNull { it.isNotEmpty() }.orEmpty()
        return found.filter { outer -> found.none { it !== outer && it.path.size > outer.path.size && it.path.subList(0, outer.path.size) == outer.path } }
    }

    /** Why [words] mean no control of [screen], and what the model can go on with. */
    fun why(words: String, screen: PhoneScreen, by: Set<PhoneAbility>): String {
        val found = meant(words, screen, by)
        if (found.size > 1) return "${found.size} controls say “$words”: ${found.told()}. Give the number of the one that is meant"
        val near = able(screen.elements + screen.beyond, by).filter { holds(it.label, plain(words)) }
        val what = if (by.isEmpty()) "Nothing" else if (PhoneAbility.Type in by) "Nothing to type in" else "Nothing to tap"
        return "$what says “$words”" + if (near.isEmpty()) "" else ", only ${near.told()} ${if (near.size == 1) "comes" else "come"} near"
    }

    /** What in view has [words] in it, as whole words. What stands in a field was typed there. */
    fun shown(words: String, screen: PhoneScreen): PhoneElement? = screen.elements.firstOrNull { it.role != FIELD && holds(it.label, plain(words)) }

    /** Whether [control] says [words] among others. */
    fun says(words: String, control: PhoneElement): Boolean = holds(control.label, plain(words))

    /** Whether [option] is what [control] is set to. A drop-down says its choice first and its name last. */
    fun chosen(option: String, control: PhoneElement): Boolean =
        parts(control).let { if (control.role == DROPDOWN) it.take(1) else it }.any { it == plain(option) }

    private fun able(elements: List<PhoneElement>, by: Set<PhoneAbility>) = elements.filter { element -> !element.terminal && (by.isEmpty() || element.abilities.any { it in by }) }

    private fun parts(element: PhoneElement) = element.label.split(" · ").map(::plain)

    /** The words before [field], up to the control before it: many forms call every field “Your answer”. */
    private fun questions(field: PhoneElement, all: List<PhoneElement>): List<String> =
        all.subList(0, all.indexOf(field)).asReversed()
            .takeWhile { it.abilities.none { ability -> ability != PhoneAbility.Scroll } && it.path.first() == field.path.first() }.map { plain(it.label) }

    /** The only field: of the page when there is one, as the browser's own is never meant with it. */
    private fun alone(field: PhoneElement, fields: List<PhoneElement>) = (fields.filter { it.inWeb }.ifEmpty { fields }).singleOrNull() === field

    /** Whether [wanted] is in [text] as whole words. */
    private fun holds(text: String, wanted: String): Boolean {
        val all = plain(text)
        if (wanted.isEmpty()) return false
        return generateSequence(all.indexOf(wanted)) { all.indexOf(wanted, it + 1) }.takeWhile { it >= 0 }
            .any { at -> !joined(all, at) && !joined(all, at + wanted.length) }
    }

    /** Whether a word goes on across [at]. Chinese writes its words without a space between them. */
    private fun joined(text: String, at: Int): Boolean {
        fun lettered(index: Int) = text.getOrNull(index)?.let { (it.isLetterOrDigit() || it.category in MARKS) && !Character.isIdeographic(it.code) } == true
        return lettered(at - 1) && lettered(at)
    }

    /** As people write it: a model types a straight quote where an app draws a curly one, and leaves out the star of a required field. */
    private fun plain(text: String): String = text.lowercase()
        .replace('’', '\'').replace('‘', '\'').replace('“', '"').replace('”', '"').replace('–', '-').replace('\u00A0', ' ')
        .trim().trimEnd(' ', '*', ':', '…', '.')

    private fun List<PhoneElement>.told() = take(MAX_TOLD).joinToString { "[${it.number}] ${it.label}" } + if (size > MAX_TOLD) "…" else ""

    private const val MAX_TOLD = 5
    private const val FIELD = "field"
    const val DROPDOWN = "dropdown"
    private val MARKS = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK)
}
