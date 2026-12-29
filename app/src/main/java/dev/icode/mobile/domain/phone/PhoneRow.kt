package dev.icode.mobile.domain.phone

/**
 * What tells a control from those that look just like it, as the "Follow" of each row of a list: the words
 * in its row, or else the one before it (docs/phone-control-engine.md, 4). A list hands the view of a row
 * that leaves to one that comes, so the same view with the same label is not yet the same control.
 */
class PhoneRow private constructor(
    private val words: Collection<String>,
    /** Nothing on its screen looks like it; the words are all of the screen's. */
    private val alone: Boolean,
    /** None of its look-alikes has the same words, with or without the numbers among them. */
    private val told: Boolean,
    private val named: Boolean,
    private val at: PhoneElement,
) {
    /** Whether a view that was in this row, and is in row [now], still belongs to the same control. */
    fun same(now: PhoneRow): Boolean {
        val unmoved = at.bounds.left == now.at.bounds.left && at.bounds.top == now.at.bounds.top
        return when {
            alone && now.alone -> true
            alone -> if (now.words.isEmpty()) unmoved else words.containsAll(now.words)
            now.alone -> if (words.isEmpty()) unmoved else now.words.containsAll(words)
            // A page keeps its views for what they show: a heading scrolled away, or a message that came, is no other row.
            at.inWeb && told && now.told && (words.containsAll(now.words) || now.words.containsAll(words)) -> true
            words == now.words -> unmoved || (words.isNotEmpty() && told && now.told)
            // A count that went up where it stands.
            else -> unmoved && named && now.named && words.filter(::lettered) == now.words.filter(::lettered)
        }
    }

    companion object {
        /** The row of each element of [screen], in their order. */
        fun of(screen: PhoneScreen): List<PhoneRow> {
            val elements = screen.elements
            val all = elements.mapTo(HashSet()) { it.label }
            val rows = arrayOfNulls<PhoneRow>(elements.size)
            elements.indices.groupBy { index -> elements[index].run { listOf(app, role, label, viewId) } }.values.forEach { alike ->
                if (alike.size == 1) {
                    rows[alike.single()] = PhoneRow(all, alone = true, told = true, named = true, elements[alike.single()])
                    return@forEach
                }
                val words = alike.mapIndexed { at, index -> words(elements, index, alike.getOrNull(at - 1), alike.getOrNull(at + 1)) }
                val same = words.groupingBy { it }.eachCount()
                val names = words.groupingBy { it.filter(::lettered) }.eachCount()
                alike.forEachIndexed { at, index ->
                    val name = words[at].filter(::lettered)
                    rows[index] = PhoneRow(words[at], alone = false, told = same[words[at]] == 1, named = name.isNotEmpty() && names[name] == 1, elements[index])
                }
            }
            return rows.map { it!! }
        }

        /** The words around element [index], whose nearest look-alikes are [before] and [after] it: elements are in the order of their tree, so a row is one stretch of them. */
        private fun words(elements: List<PhoneElement>, index: Int, before: Int?, after: Int?): List<String> {
            val path = elements[index].path
            val shared = listOfNotNull(before, after).maxOf { other -> path.zip(elements[other].path).takeWhile { (mine, its) -> mine == its }.size }
            val row = path.take(shared + 1)
            fun inRow(other: Int) = elements[other].path.let { it.size >= row.size && it.subList(0, row.size) == row }
            var first = index
            while (first > 0 && inRow(first - 1)) first--
            var last = index
            while (last < elements.lastIndex && inRow(last + 1)) last++
            val said = (first..last).filter { it != index }.map { elements[it].label }.filter(String::isNotEmpty)
            if (said.isNotEmpty()) return said
            // Side by side with its look-alikes, as the fields of a plain form: the words just before it.
            return (first - 1 downTo (before ?: -1) + 1).map(elements::get)
                .takeWhile { it.path.size > shared && it.path.subList(0, shared) == path.subList(0, shared) }
                .firstOrNull { it.label.isNotEmpty() }?.let { listOf(it.label) }.orEmpty()
        }

        private fun lettered(word: String) = word.any(Char::isLetter)
    }
}
