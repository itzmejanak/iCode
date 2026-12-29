package dev.icode.mobile.domain.phone

/**
 * The screen as the model reads it (docs/voice-and-phone-control.md): one line per element that shows
 * text or can be acted on, numbered in reading order. Hidden and off-screen views and pure layouts are
 * left out; a row that can be tapped reads as one element with what its children say, as TalkBack
 * reads it; a password's text is never read; overlays — iCode's bubble and glow among them — are not
 * on the screen the model sees.
 */
object PhoneReading {
    /** The deepest a tree is read: Mobilerun Portal's guard, for apps that nest without end. */
    const val MAX_DEPTH = 128

    /** Elements listed at most; the rest are counted. */
    const val MAX_ELEMENTS = 300

    /** Characters of a native label at most. */
    const val MAX_LABEL = 100

    /** Characters of a plain webpage text block at most, so articles and messages stay readable. */
    const val MAX_WEB_TEXT = 280

    /** [windows], top-most first as Android lists them, read as screen [id]. */
    fun screen(id: Int, windows: List<PhoneWindow>, display: PhoneBounds? = null, ownPackage: String? = null, snapshotVersion: Long = 0L, windowVersion: Long = 0L): PhoneScreen {
        val elements = mutableListOf<PhoneElement>()
        val front = windows.firstOrNull { it.active && (it.kind == PhoneWindow.Kind.App || it.kind == PhoneWindow.Kind.System) }
            ?: windows.firstOrNull { it.kind == PhoneWindow.Kind.App }
            ?: windows.firstOrNull { it.kind == PhoneWindow.Kind.System }
        var hasWeb = PhoneWeb.isBrowserPackage(front?.app.orEmpty())
        var loading = false
        val occluders = mutableListOf<PhoneBounds>()
        // Active popup/dialog windows are read first (keeping original indices for element paths)
        // so popup options are never buried or truncated past MAX_ELEMENTS behind a long background page.
        windows.withIndex().sortedByDescending { it.value.active }.forEach { (index, window) ->
            val readableOverlay = window.kind == PhoneWindow.Kind.Overlay &&
                window.app.isNotEmpty() &&
                window.app != ownPackage &&
                (window.active || front == null || window.app == front.app || window.app == "android")
            if (window.kind == PhoneWindow.Kind.App || window.kind == PhoneWindow.Kind.System || readableOverlay) {
                val before = elements.size
                window.root?.let { root ->
                    val flags = Flags(windowTitle = window.title, terminalCue = PhoneTerminal.windowHasTerminalCue(root, window.title), occluders = occluders)
                    read(root, window.app, listOf(index), 0, display, inWeb = false, flags, elements)
                    if (flags.web) hasWeb = true
                    if (flags.loading) loading = true
                }
                if (elements.size > before) window.bounds?.takeUnless { it.empty }?.let { occluders += it }
            }
        }
        val listed = elements.take(MAX_ELEMENTS).mapIndexed { index, element -> element.copy(number = index + 1) }
        return PhoneScreen(
            id = id,
            app = front?.app.orEmpty(),
            title = front?.title,
            elements = listed,
            keyboard = windows.any { it.kind == PhoneWindow.Kind.Keyboard },
            more = (elements.size - MAX_ELEMENTS).coerceAtLeast(0),
            web = hasWeb,
            loading = loading,
            displayWidth = display?.width ?: 0,
            displayHeight = display?.height ?: 0,
            snapshotVersion = snapshotVersion,
            windowVersion = windowVersion,
        )
    }

    /** [screen] as the model reads it. */
    fun text(screen: PhoneScreen): String = buildString {
        append("Screen ${screen.id}").apply { if (screen.snapshotVersion > 0L) append(" · v${screen.snapshotVersion}") }.append(" · ")
        appendLine(screen.title?.let { "$it (${screen.app})" } ?: screen.app.ifEmpty { "nothing in front" })
        if (screen.loading) appendLine("The page is still loading.")
        if (screen.keyboard) appendLine("The keyboard is open.")
        if (screen.elements.isEmpty()) appendLine("Nothing on it can be read as text.")
        screen.elements.forEach { element ->
            val showBlock = element.terminal && element.terminalOutput.isNotEmpty() && ('\n' in element.terminalOutput || element.terminalOutput.length > element.label.length)
            appendLine(if (showBlock) line(element.copy(label = "")) else line(element))
            if (showBlock) element.terminalOutput.lineSequence().forEach { append("  | ").appendLine(it) }
        }
        if (screen.more > 0) appendLine("(${screen.more} more elements not listed: scroll, or look at the screen)")
    }.trimEnd()

    /** `[3] switch "Wi‑Fi" · on · tap`. */
    fun line(element: PhoneElement): String = buildString {
        append("[${element.number}] ${element.role}")
        if (element.label.isNotEmpty()) append(" \"${element.label}\"")
        element.states.forEach { append(" · $it") }
        if (element.abilities.isNotEmpty()) append(" · " + PhoneAbility.entries.filter { it in element.abilities }.joinToString("/") { it.word })
    }

    private class Flags(val windowTitle: String? = null, val terminalCue: Boolean = false, val occluders: List<PhoneBounds> = emptyList(), var web: Boolean = false, var loading: Boolean = false) {
        fun occluded(bounds: PhoneBounds): Boolean = occluders.any { it.contains(bounds.centerX, bounds.centerY) }
    }

    private fun childPath(path: List<Int>, fallbackIndex: Int, child: PhoneNode): List<Int> =
        path + (if (child.childIndex >= 0) child.childIndex else fallbackIndex)

    private fun read(
        node: PhoneNode,
        app: String,
        path: List<Int>,
        depth: Int,
        clip: PhoneBounds?,
        inWeb: Boolean,
        flags: Flags,
        into: MutableList<PhoneElement>,
    ) {
        if (depth > MAX_DEPTH) return
        val webRoot = node.className.contains("WebView")
        val nodeInWeb = inWeb || webRoot
        if (webRoot) flags.web = true
        val visibleBounds = clip?.let { node.bounds.intersect(it) } ?: node.bounds
        // Zero-height/invisible portal roots (e.g. GitHub __primerPortalRoot__, Radix/MUI/Shadcn portals)
        // wrap visible position:fixed popups/menus: skip emitting the empty wrapper, but still read children.
        if (!node.visible || visibleBounds.empty) {
            val canDescend = (!node.scrollable || node.bounds.empty) && node.children.isNotEmpty()
            if (canDescend) {
                node.children.forEachIndexed { i, child -> read(child, app, childPath(path, i, child), depth + 1, clip, nodeInWeb, flags, into) }
            }
            return
        }
        if (node.loading) flags.loading = true

        val terminal = !nodeInWeb && PhoneTerminal.isTerminalNode(node, app, flags.windowTitle, flags.terminalCue)
        val abilities = abilities(node, terminal)
        val editable = isEditable(node)
        val isLeafInteractive = editable || terminal || PhoneAbility.Tap in abilities || PhoneAbility.Slide in abilities
        val nextClip = if (node.scrollable || webRoot) visibleBounds else clip
        val covered = flags.occluded(visibleBounds)

        if (isLeafInteractive) {
            if (!covered) {
                val words = (listOfNotNull(own(node)) + if (editable || terminal) emptyList() else said(node.children, depth + 1, nextClip)).distinct()
                into += element(node, words, abilities, app, path, visibleBounds, nodeInWeb, terminal)
            }
            node.children.forEachIndexed { i, child -> readActionable(child, app, childPath(path, i, child), depth + 1, nextClip, nodeInWeb, flags, into) }
            return
        }
        if (abilities.isNotEmpty()) {
            // Scroll-only or hold-only container (WebView, RecyclerView, browser toolbar): keep container
            // itself but recurse with read() so webpage prose and JS-only controls are never dropped.
            if (!covered) into += element(node, listOfNotNull(own(node)), abilities, app, path, visibleBounds, nodeInWeb, terminal = false)
            node.children.forEachIndexed { i, child -> read(child, app, childPath(path, i, child), depth + 1, nextClip, nodeInWeb, flags, into) }
            return
        }
        val label = own(node)
        if (label != null) {
            if (!covered) into += element(node, listOf(label), abilities, app, path, visibleBounds, nodeInWeb, terminal = false)
            node.children.forEachIndexed { i, child -> read(child, app, childPath(path, i, child), depth + 1, nextClip, nodeInWeb, flags, into) }
            return
        }
        val fallback = webFallbackLabel(node, nodeInWeb, visibleBounds)
        if (fallback != null) {
            if (!covered) into += element(node, listOfNotNull(fallback.takeIf { it.isNotEmpty() }), abilities, app, path, visibleBounds, nodeInWeb, terminal = false)
            node.children.forEachIndexed { i, child -> readActionable(child, app, childPath(path, i, child), depth + 1, nextClip, nodeInWeb, flags, into) }
            return
        }
        node.children.forEachIndexed { i, child -> read(child, app, childPath(path, i, child), depth + 1, nextClip, nodeInWeb, flags, into) }
    }

    /** Under a leaf control: only nested controls are listed apart; passive text belongs to the parent. */
    private fun readActionable(
        node: PhoneNode,
        app: String,
        path: List<Int>,
        depth: Int,
        clip: PhoneBounds?,
        inWeb: Boolean,
        flags: Flags,
        into: MutableList<PhoneElement>,
    ) {
        if (depth > MAX_DEPTH) return
        if (node.className.contains("WebView")) flags.web = true
        val visibleBounds = clip?.let { node.bounds.intersect(it) } ?: node.bounds
        if (!node.visible || visibleBounds.empty) {
            val canDescend = (!node.scrollable || node.bounds.empty) && node.children.isNotEmpty()
            if (canDescend) {
                node.children.forEachIndexed { i, child -> readActionable(child, app, childPath(path, i, child), depth + 1, clip, inWeb, flags, into) }
            }
            return
        }
        if (node.loading) flags.loading = true
        if (abilities(node).isNotEmpty() || isEditable(node) || (!inWeb && PhoneTerminal.isTerminalNode(node, app, flags.windowTitle, flags.terminalCue))) {
            return read(node, app, path, depth, clip, inWeb, flags, into)
        }
        node.children.forEachIndexed { i, child -> readActionable(child, app, childPath(path, i, child), depth + 1, clip, inWeb, flags, into) }
    }

    private fun said(nodes: List<PhoneNode>, depth: Int, clip: PhoneBounds?): List<String> = nodes.flatMap { node ->
        val visibleBounds = clip?.let { node.bounds.intersect(it) } ?: node.bounds
        when {
            depth > MAX_DEPTH || !node.visible || visibleBounds.empty -> emptyList()
            abilities(node).isNotEmpty() || isEditable(node) -> emptyList()
            else -> listOfNotNull(own(node)) + said(node.children, depth + 1, clip)
        }
    }

    private fun element(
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
            val limit = if (inWeb && abilities.isEmpty() && !editable) MAX_WEB_TEXT else MAX_LABEL
            shortened(raw, limit)
        }
        return PhoneElement(0, if (terminal) "terminal" else role(node), label, states(node), abilities, bounds, app, path, inWeb, terminal, terminalOutput, node.viewId, node.className)
    }

    /** Keeps unlabelled icon wrappers (`svg-icon`) and `<canvas>` nodes discoverable inside a webpage. */
    private fun webFallbackLabel(node: PhoneNode, inWeb: Boolean, bounds: PhoneBounds): String? {
        if (!inWeb || bounds.width < MIN_WEB_BOX || bounds.height < MIN_WEB_BOX) return null
        val isLeafImage = node.className.substringAfterLast('.').contains("Image") && node.children.isEmpty()
        val id = idName(node.viewId)
        if (id != null && (isLeafImage || !hasDescendantText(node.children, 0))) return id
        return if (isLeafImage) "" else null
    }

    private fun hasDescendantText(nodes: List<PhoneNode>, depth: Int): Boolean =
        depth <= 4 && nodes.any { own(it) != null || hasDescendantText(it.children, depth + 1) }

    private fun own(node: PhoneNode): String? =
        PhoneWeb.named((if (node.password || isEditable(node)) null else clean(node.text)) ?: clean(node.description), clean(node.supplement))

    private fun isEditable(node: PhoneNode): Boolean = node.editable || node.supportsSetText

    private fun abilities(node: PhoneNode, terminal: Boolean = false): Set<PhoneAbility> {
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
                !clean(node.text).isNullOrEmpty() && clean(node.text) != clean(node.hint) -> add("\"${shortened(clean(node.text)!!, MAX_LABEL)}\"")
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
