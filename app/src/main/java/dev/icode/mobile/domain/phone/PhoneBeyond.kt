package dev.icode.mobile.domain.phone

/**
 * What an app already reports of a page or list outside the part that shows (docs/phone-control-engine.md, N3).
 * All of it is known by number, so a control is the same one wherever the page is scrolled, and an act on it
 * brings it into view. Of what lies further down, the model is told what a form needs: its fields, choices
 * and buttons, and the words before each.
 */
internal object PhoneBeyond {
    /** Listed at most; the rest is counted. */
    const val MAX_LISTED = 40

    /** What the model is told of [screen]'s part further down: elements, and how many more there are. */
    fun listed(screen: PhoneScreen): Pair<List<PhoneElement>, Int> {
        val told = mutableListOf<PhoneElement>()
        var words: PhoneElement? = null
        screen.below.forEach { element ->
            val asks = element.role in ASKING && !element.terminal
            when {
                asks -> { words?.let(told::add); told += element; words = null }
                element.role == "button" && element.label.isNotEmpty() && PhoneAbility.Tap in element.abilities -> { told += element; words = null }
                element.label.isNotEmpty() -> words = element.takeIf { it.abilities.isEmpty() }
            }
        }
        return told.take(MAX_LISTED) to (told.size - MAX_LISTED).coerceAtLeast(0)
    }

    enum class Way { Above, Below }

    /**
     * Where [node], which is not in view, lies from [clip], the part of the page that shows; null when beside it,
     * or when something in it does show: a page hangs its open menus on an empty box at its end. Android tells the
     * place of what is further down by its top alone, and of what is further up by its bottom.
     */
    fun way(node: PhoneNode, clip: PhoneBounds): Way? {
        val way = when {
            node.bounds.left >= clip.right || node.bounds.right <= clip.left -> null
            node.bounds.top >= clip.bottom -> Way.Below
            node.bounds.bottom <= clip.top -> Way.Above
            else -> null
        }
        return way?.takeUnless { shows(node, clip) }
    }

    private fun shows(node: PhoneNode, clip: PhoneBounds): Boolean =
        node.children.any { (it.visible && !it.bounds.intersect(clip).empty) || shows(it, clip) }

    /** [node] as it reads once it is scrolled into view. */
    fun inView(node: PhoneNode): PhoneNode = node.copy(
        visible = true,
        bounds = node.bounds.copy(bottom = maxOf(node.bounds.bottom, node.bounds.top + 1)),
        children = node.children.map(::inView),
    )

    private val ASKING = setOf("field", "checkbox", "radio", "switch", "slider", "dropdown")
}
