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

    /** [screen] with each control's own number; [view] is where one was read from. */
    @Synchronized
    fun lasting(screen: PhoneScreen, view: (PhoneElement) -> V?): PhoneScreen {
        // Between two windows there is nothing to read, and nothing to compare the next screen with.
        if (screen.elements.isEmpty()) return screen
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
        val listed = screen.elements.mapIndexed { index, element ->
            element.copy(number = numbers[index] ?: ++highest).also { now -> views[index]?.let { known[it] = Known(now.number, now, rows[index], looks) } }
        }
        return screen.copy(elements = listed).also { before = it }
    }

    /** Seen on the last look, it may say something else in part; seen longer ago, it has to say the same. One of many that look the same has to be in the same row. */
    private fun still(was: Known, now: PhoneElement, row: PhoneRow, screen: PhoneScreen): Boolean {
        val last = before?.takeIf { was.at == looks }
        if (last == null && was.element.label != now.label && !was.element.terminal) return false
        if (was.element.label == now.label && !was.element.terminal && !was.row.same(row)) return false
        return PhoneTarget.still(was.element, now, last ?: screen, screen)
    }

    private companion object {
        /** Some ten long screens. */
        const val KEPT = 1_000
    }
}
