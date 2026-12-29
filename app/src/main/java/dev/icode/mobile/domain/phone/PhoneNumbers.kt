package dev.icode.mobile.domain.phone

/**
 * The numbers the model names controls by (docs/phone-control-engine.md, 4): a control keeps its own for as
 * long as it exists, and no other ever gets it, so an old number points at the same control or at none.
 * [V] is the phone's view a control was read from.
 */
class PhoneNumbers<V : Any> {
    /** What had [number] when it was last seen, on the look [at], and its [row] then. */
    private class Known(val number: Int, val element: PhoneElement, val row: PhoneRow, val at: Int)

    private val known = object : LinkedHashMap<V, Known>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<V, Known>) = size > KEPT
    }
    private var before: PhoneScreen? = null
    private var looks = 0
    private var highest = 0

    /** [shown] with each control's own number, those beyond the part in view as well; [view] is where one was read from. */
    @Synchronized
    fun lasting(shown: PhoneScreen, view: (PhoneElement) -> V?): PhoneScreen {
        // Between two windows there is nothing to read, and nothing to compare the next screen with.
        if (shown.elements.isEmpty()) return shown
        val screen = whole(shown)
        val views = screen.elements.map(view)
        val rows = PhoneRow.of(screen)
        val taken = HashSet<Int>()
        val numbers = screen.elements.mapIndexedTo(ArrayList<Int?>()) { index, now ->
            views[index]?.let(known::get)?.takeIf { still(it, now, rows[index], screen) && taken.add(it.number) }?.number
        }
        // Drawn anew in another view: the one control that says and is the same.
        if (null in numbers) before?.let { last ->
            last.elements.filter { it.number !in taken }.forEach { was ->
                val index = PhoneTarget.elsewhere(was, last, screen)?.let(screen.elements::indexOf) ?: return@forEach
                if (numbers[index] == null) numbers[index] = was.number
            }
        }
        looks++
        // New ones in view are numbered first, as the model reads them first; then those further down.
        val below = shown.below.mapTo(HashSet()) { it.path }
        val above = shown.above.mapTo(HashSet()) { it.path }
        fun part(element: PhoneElement) = if (element.path in above) 2 else if (element.path in below) 1 else 0
        val order = screen.elements.indices.sortedBy { part(screen.elements[it]) }
        order.forEach { index -> if (numbers[index] == null) numbers[index] = ++highest }
        val listed = screen.elements.mapIndexed { index, element ->
            element.copy(number = numbers[index]!!).also { now -> views[index]?.let { known[it] = Known(now.number, now, rows[index], looks) } }
        }
        before = screen.copy(elements = listed)
        val parts = listed.groupBy(::part)
        return shown.copy(elements = parts[0].orEmpty(), below = parts[1].orEmpty(), above = parts[2].orEmpty())
    }

    /** [screen] with what lies beyond it at its place among the rest, as if all of it were in view. */
    private fun whole(screen: PhoneScreen): PhoneScreen {
        if (screen.beyond.isEmpty()) return screen
        val windows = screen.elements.map { it.path.first() }.distinct()
        val all = (screen.elements + screen.beyond).sortedWith(compareBy<PhoneElement> { windows.indexOf(it.path.first()) }.thenComparing { a, b -> inTree(a.path, b.path) })
        return screen.copy(elements = all, below = emptyList(), above = emptyList())
    }

    private fun inTree(one: List<Int>, other: List<Int>): Int =
        one.zip(other).firstOrNull { (a, b) -> a != b }?.let { (a, b) -> a.compareTo(b) } ?: one.size.compareTo(other.size)

    /**
     * Seen on the last look, it may say something else in part; seen longer ago, it has to say the same, but for a
     * drop-down, whose list lay over it while its choice changed. One of many that look the same has to be in the same row.
     */
    private fun still(was: Known, now: PhoneElement, row: PhoneRow, screen: PhoneScreen): Boolean {
        val last = before?.takeIf { was.at == looks }
        if (last == null && was.element.label != now.label && !was.element.terminal && now.role != PhoneWords.DROPDOWN) return false
        if (was.element.label == now.label && !was.element.terminal && !was.row.same(row)) return false
        return PhoneTarget.still(was.element, now, last ?: screen, screen)
    }

    private companion object {
        /** Some ten long screens, or a few with all that lies beyond them. */
        const val KEPT = 2_000
    }
}
