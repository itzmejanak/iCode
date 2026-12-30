package dev.icode.mobile.domain.phone

import dev.icode.mobile.domain.phone.PhoneElements.abilities
import dev.icode.mobile.domain.phone.PhoneElements.element
import dev.icode.mobile.domain.phone.PhoneElements.isEditable
import dev.icode.mobile.domain.phone.PhoneElements.own
import dev.icode.mobile.domain.phone.PhoneElements.said
import dev.icode.mobile.domain.phone.PhoneElements.webFallbackLabel

/**
 * The screen as the model reads it (docs/voice-and-phone-control.md): one line per element that shows
 * text or can be acted on, numbered in reading order. Hidden views and pure layouts are left out, and what
 * lies beyond the part that shows is kept apart ([PhoneBeyond]); a row that can be tapped reads as one element with what its children say, as TalkBack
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
    fun screen(id: Int, windows: List<PhoneWindow>, display: PhoneBounds? = null, ownPackage: String? = null, snapshotVersion: Long = 0L): PhoneScreen {
        val elements = mutableListOf<PhoneElement>()
        val front = windows.firstOrNull { it.active && (it.kind == PhoneWindow.Kind.App || it.kind == PhoneWindow.Kind.System) }
            ?: windows.firstOrNull { it.kind == PhoneWindow.Kind.App }
            ?: windows.firstOrNull { it.kind == PhoneWindow.Kind.System }
        var hasWeb = PhoneWeb.isBrowserPackage(front?.app.orEmpty())
        var loading = false
        val occluders = mutableListOf<PhoneBounds>()
        var above = emptyList<PhoneElement>()
        var below = emptyList<PhoneElement>()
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
                    val flags = Flags(display, windowTitle = window.title, terminalCue = PhoneTerminal.windowHasTerminalCue(root, window.title), occluders = occluders)
                    read(root, window.app, listOf(index), 0, display, inWeb = false, flags, elements)
                    if (flags.web) hasWeb = true
                    if (flags.loading) loading = true
                    if (window === front) {
                        val dialog = PhoneWeb.dialog(root, listOf(index)).orEmpty()
                        fun reachable(all: List<PhoneElement>) = all.filter { it.path.take(dialog.size) == dialog }
                        above = reachable(flags.above).takeLast(MAX_ELEMENTS)
                        below = reachable(flags.below).take(MAX_ELEMENTS)
                    }
                }
                if (elements.size > before) window.bounds?.takeUnless { it.empty }?.let { occluders += it }
            }
        }
        val listed = elements.take(MAX_ELEMENTS).mapIndexed { index, element -> element.copy(number = index + 1) }
        fun after(count: Int, all: List<PhoneElement>) = all.mapIndexed { index, element -> element.copy(number = count + index + 1) }
        return PhoneScreen(
            id = id,
            app = front?.app.orEmpty(),
            title = front?.title,
            elements = listed,
            below = after(listed.size, below),
            above = after(listed.size + below.size, above),
            keyboard = windows.any { it.kind == PhoneWindow.Kind.Keyboard },
            more = (elements.size - MAX_ELEMENTS).coerceAtLeast(0),
            web = hasWeb,
            // Nothing is done in iCode's own page, so there is nothing to wait for in it.
            loading = loading && front?.app != ownPackage,
            displayWidth = display?.width ?: 0,
            displayHeight = display?.height ?: 0,
            snapshotVersion = snapshotVersion,
        )
    }

    /** [screen] as the model reads it. */
    fun text(screen: PhoneScreen): String = buildString {
        append("Screen ${screen.id} · ")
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
        val (further, more) = PhoneBeyond.listed(screen)
        if (further.isNotEmpty()) appendLine("Further down, an act on one of these brings it into view:")
        further.forEach { appendLine(line(it)) }
        if (more > 0) appendLine("($more more further down: scroll)")
    }.trimEnd()

    /** `[3] switch "Wi‑Fi" · on · tap`. */
    fun line(element: PhoneElement): String = buildString {
        append("[${element.number}] ${element.role}")
        if (element.label.isNotEmpty()) append(" \"${element.label}\"")
        element.states.forEach { append(" · $it") }
        if (element.abilities.isNotEmpty()) append(" · " + PhoneAbility.entries.filter { it in element.abilities }.joinToString("/") { it.word })
    }

    private class Flags(
        val display: PhoneBounds?,
        val windowTitle: String? = null,
        val terminalCue: Boolean = false,
        val occluders: List<PhoneBounds> = emptyList(),
        var web: Boolean = false,
        var loading: Boolean = false,
    ) {
        val above = mutableListOf<PhoneElement>()
        val below = mutableListOf<PhoneElement>()

        /** Where [node], not in view, is kept when a page or list whose shown part is [clip] can be scrolled to it. */
        fun beyond(node: PhoneNode, clip: PhoneBounds?): MutableList<PhoneElement>? = when (clip?.takeIf { it !== display }?.let { PhoneBeyond.way(node, it) }) {
            PhoneBeyond.Way.Above -> above
            PhoneBeyond.Way.Below -> below
            null -> null
        }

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
            flags.beyond(node, clip)?.let { kept ->
                read(PhoneBeyond.inView(node), app, path, depth, clip = null, nodeInWeb, Flags(flags.display, flags.windowTitle, flags.terminalCue), kept)
                return
            }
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
}
