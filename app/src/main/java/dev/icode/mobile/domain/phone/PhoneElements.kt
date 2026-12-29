package dev.icode.mobile.domain.phone

/**
 * How one view reads as an element of the screen ([PhoneReading]): its role, what it says, its states and
 * what it can be asked to do.
 */
internal object PhoneElements {
    fun said(nodes: List<PhoneNode>, depth: Int, clip: PhoneBounds?): List<String> = nodes.flatMap { node ->
        val visibleBounds = clip?.let { node.bounds.intersect(it) } ?: node.bounds
        when {
            depth > PhoneReading.MAX_DEPTH || !node.visible || visibleBounds.empty -> emptyList()
            abilities(node).isNotEmpty() || isEditable(node) -> emptyList()
            else -> listOfNotNull(own(node)) + said(node.children, depth + 1, clip)
        }
    }

    fun element(
        node: PhoneNode,
        words: List<String>,
        abilities: Set<PhoneAbility>,
        app: String,
        path: List<Int>,
        bounds: PhoneBounds,
        inWeb: Boolean,
        terminal: Boolean,
    ): PhoneElement {
        val editable = isEditable(node)
        val rawTerminal = if (terminal) PhoneTerminal.rawText(node) else null
        val terminalOutput = if (terminal) PhoneTerminal.viewportTranscript(rawTerminal) else ""
        val label = if (terminal) {
            PhoneTerminal.tailPreview(rawTerminal).ifEmpty { idName(node.viewId).orEmpty() }
        } else {
            val raw = when {
                editable -> listOfNotNull(own(node) ?: clean(node.hint) ?: idName(node.viewId)).joinToString()
                words.isNotEmpty() -> words.joinToString(" · ")
                abilities.isNotEmpty() -> idName(node.viewId).orEmpty()
                else -> ""
            }
            val limit = if (inWeb && abilities.isEmpty() && !editable) PhoneReading.MAX_WEB_TEXT else PhoneReading.MAX_LABEL
            shortened(raw, limit)
        }
        return PhoneElement(0, if (terminal) "terminal" else role(node), label, states(node), abilities, bounds, app, path, inWeb, terminal, terminalOutput, node.viewId, node.className)
    }

    /** Keeps unlabelled icon wrappers (`svg-icon`) and `<canvas>` nodes discoverable inside a webpage. */
    fun webFallbackLabel(node: PhoneNode, inWeb: Boolean, bounds: PhoneBounds): String? {
        if (!inWeb || bounds.width < MIN_WEB_BOX || bounds.height < MIN_WEB_BOX) return null
        val isLeafImage = node.className.substringAfterLast('.').contains("Image") && node.children.isEmpty()
        val id = idName(node.viewId)
        if (id != null && (isLeafImage || !hasDescendantText(node.children, 0))) return id
        return if (isLeafImage) "" else null
    }

    private fun hasDescendantText(nodes: List<PhoneNode>, depth: Int): Boolean =
        depth <= 4 && nodes.any { own(it) != null || hasDescendantText(it.children, depth + 1) }

    fun own(node: PhoneNode): String? =
        PhoneWeb.named((if (node.password || isEditable(node)) null else clean(node.text)) ?: clean(node.description), clean(node.supplement))

    fun isEditable(node: PhoneNode): Boolean = node.editable || node.supportsSetText

    fun abilities(node: PhoneNode, terminal: Boolean = false): Set<PhoneAbility> {
        if (!node.enabled) return emptySet()
        return buildSet {
            if (node.clickable || node.checkable || node.supportsClick) add(PhoneAbility.Tap)
            if (node.longClickable) add(PhoneAbility.Hold)
            if (isEditable(node) || terminal) add(PhoneAbility.Type)
            if (node.scrollable) add(PhoneAbility.Scroll)
            if (node.supportsProgress) add(PhoneAbility.Slide)
        }
    }

    private fun states(node: PhoneNode): List<String> = buildList {
        if (isEditable(node)) {
            when {
                node.password -> add("password")
                !clean(node.text).isNullOrEmpty() && clean(node.text) != clean(node.hint) -> add("\"${shortened(clean(node.text)!!, PhoneReading.MAX_LABEL)}\"")
                else -> add("empty")
            }
        }
        if (node.checkable) add(if (role(node) == "switch") (if (node.checked) "on" else "off") else (if (node.checked) "checked" else "unchecked"))
        node.progress?.let { add("${(it.coerceIn(0f, 1f) * 100).toInt()}%") }
        node.expanded?.let { add(if (it) "expanded" else "collapsed") }
        if (node.selected) add("selected")
        if (!node.enabled) add("disabled")
        if (node.focused) add("focused")
    }

    /** The element's kind, from its class and Chromium/ARIA role metadata. */
    fun role(node: PhoneNode): String {
        val name = node.className.substringAfterLast('.')
        return when {
            isEditable(node) || name.contains("EditText") -> "field"
            name.contains("Switch") || name.contains("ToggleButton") -> "switch"
            name.contains("CheckBox") || name.contains("CheckedTextView") -> "checkbox"
            name.contains("RadioButton") -> "radio"
            name.contains("SeekBar") || name.contains("Slider") || name.contains("RatingBar") -> "slider"
            name.contains("ProgressBar") -> "progress"
            name.contains("WebView") -> "web page"
            else -> PhoneWeb.roleFromMetadata(node.roleDescription) ?: when {
                name.contains("MenuItem") -> "menu item"; name.contains("Button") -> "button"
                name.contains("Image") -> "image"; name.contains("Tab") -> "tab"
                node.scrollable || LISTS.any { name.contains(it) } -> "list"
                name.contains("TextView") || name == "Text" -> "text"
                node.clickable || node.supportsClick -> "item"; else -> "text"
            }
        }
    }

    private fun idName(viewId: String?): String? = viewId?.substringAfterLast('/')?.replace('_', ' ')?.replace('-', ' ')?.trim()?.takeIf { it.isNotBlank() }

    private fun clean(text: String?): String? = text?.replace(WHITESPACE, " ")?.trim()?.takeIf { it.isNotEmpty() }

    private fun shortened(text: String, limit: Int): String = if (text.length <= limit) text else text.take(limit - 1).trimEnd() + "…"

    private val WHITESPACE = Regex("\\s+")
    private val LISTS = listOf("RecyclerView", "ListView", "ScrollView", "GridView", "ViewPager", "Pager")
    private const val MIN_WEB_BOX = 20
}
