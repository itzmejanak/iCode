package dev.icode.mobile.domain.phone

/**
 * Which control of a screen is meant (docs/phone-control-engine.md, 4): the one that is the same view and
 * still says what it said, wherever it moved. A place on the screen is never what a control is known by.
 */
object PhoneTarget {
    /**
     * [now] is Android's very same view as [was]. Is it still the same control, or was the view handed to
     * another row, as lists do? What it says may change in part, a time or a count, while its name is its own.
     */
    fun still(was: PhoneElement, now: PhoneElement, before: PhoneScreen, after: PhoneScreen): Boolean {
        if (was.role != now.role || was.viewId != now.viewId || was.app != now.app) return false
        if (was.terminal || was.label == now.label) return true
        if (was.role == FIELD) return was.label.isEmpty() || now.label.isEmpty()
        val name = name(was)
        return name.any(Char::isLetter) && name == name(now) && before.alone(name, was.role) && after.alone(name, was.role)
    }

    /** The view of [was] is gone or another row's now: the one element that says and is the same, or null. */
    fun elsewhere(was: PhoneElement, before: PhoneScreen, after: PhoneScreen): PhoneElement? {
        if (was.label.isEmpty() && was.viewId == null) return null
        fun PhoneElement.same() = app == was.app && role == was.role && label == was.label && viewId == was.viewId && inWeb == was.inWeb
        return if (before.elements.count { it.same() } == 1) after.elements.singleOrNull { it.same() } else null
    }

    /**
     * Whether a page's control is told to click instead of touched. A real button, link or box takes it, and
     * it cannot miss when the page moves. What opens a list often listens to the finger alone, as does what
     * the page draws out of plain boxes: those are touched.
     */
    fun told(element: PhoneElement): Boolean = element.inWeb && PhoneAbility.Tap in element.abilities && element.role in CONTROLS && element.states.none { it in OPENS }

    /**
     * Where a finger touches [target] and nothing that lies over it: its middle, or else the nearest place
     * that is free. Null when all of it is covered.
     */
    fun point(target: PhoneElement, screen: PhoneScreen): PhonePoint? {
        val box = target.bounds
        if (box.empty) return null
        val over = screen.elements.filter { it.covers(target) }
        return SPOTS.map { (x, y) -> PhonePoint(box.left + box.width * x, box.top + box.height * y) }
            .firstOrNull { spot -> over.none { it.bounds.contains(spot.x.toInt(), spot.y.toInt()) } }
    }

    /** Where a finger meant for ([x], [y]) goes, now that the control that [was] there is at [now]. */
    fun followed(x: Int, y: Int, was: PhoneBounds, now: PhoneBounds): PhonePoint = when {
        now.width == was.width && now.height == was.height -> PhonePoint((x + now.left - was.left).toFloat(), (y + now.top - was.top).toFloat())
        now.contains(x, y) -> PhonePoint(x.toFloat(), y.toFloat())
        else -> PhonePoint(now.centerX.toFloat(), now.centerY.toFloat())
    }

    /** Only what takes touches counts; what is around the target, in it, or drawn before it as its background does not. */
    private fun PhoneElement.covers(target: PhoneElement): Boolean {
        if (abilities.none { it != PhoneAbility.Scroll } || app != target.app || path == target.path) return false
        if (path.starts(target.path) || target.path.starts(path)) return false
        val around = bounds.intersect(target.bounds) == target.bounds
        return !(around && path.before(target.path))
    }

    /** The part of a label that names the control: the first; a drop-down says its choice first and its name last. */
    private fun name(element: PhoneElement): String =
        element.label.split(PART).let { if (element.role == "dropdown") it.last() else it.first() }

    private fun PhoneScreen.alone(name: String, role: String) = elements.count { it.role == role && name(it) == name } == 1

    private fun List<Int>.starts(with: List<Int>) = size >= with.size && subList(0, with.size) == with

    private fun List<Int>.before(other: List<Int>): Boolean {
        val at = zip(other).indexOfFirst { (mine, theirs) -> mine != theirs }
        return at >= 0 && this[at] < other[at]
    }

    private const val FIELD = "field"
    private val CONTROLS = setOf("button", "link", "checkbox", "radio", "switch", "tab", "menu item")
    private val OPENS = setOf("collapsed", "expanded")
    private const val PART = " · "

    /** From the middle outwards. */
    private val SPOTS = listOf(0.5f, 0.3f, 0.7f, 0.1f, 0.9f).flatMap { y -> listOf(0.5f, 0.25f, 0.75f, 0.08f, 0.92f).map { x -> x to y } }
}
