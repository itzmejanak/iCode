package dev.icode.mobile.domain.phone

/**
 * Pure web-browser classification and screen-outcome fingerprinting for phone control
 * (docs/voice-and-phone-control.md). Keeps Chromium/Firefox/OEM browser heuristics and
 * change-detection rules testable on the JVM with no Android dependency.
 */
object PhoneWeb {
    /**
     * Whether a view that is shown says something is still loading. One known by its id alone counts only
     * without [children]: Chrome keeps the place of its bar on the screen, empty, on every finished page.
     */
    fun loads(className: String, viewId: String?, role: String?, progress: Float?, children: Int, childLoads: Boolean): Boolean {
        val incomplete = progress == null || progress < 1f
        return (incomplete && (BARS.any { it in className } || role.equals("progressbar", ignoreCase = true))) ||
            (viewId != null && LOADING_IDS.any { viewId.contains(it, ignoreCase = true) } && (childLoads || (children == 0 && incomplete)))
    }

    fun isDialog(className: String, role: String?): Boolean =
        className.contains("Dialog", ignoreCase = true) || role?.lowercase() in DIALOGS

    /** The path of the dialog that shows in [root], the one drawn last when there are several; [path] is the root's own. */
    fun dialog(root: PhoneNode, path: List<Int>): List<Int>? {
        for (index in root.children.indices.reversed()) {
            val child = root.children[index]
            dialog(child, path + (if (child.childIndex >= 0) child.childIndex else index))?.let { return it }
        }
        return path.takeIf { root.dialog && root.visible && !root.bounds.empty }
    }

    /** What a view [says] together with its [name] from elsewhere: neither twice, when one is in the other. */
    fun named(says: String?, name: String?): String? = when {
        says == null || name == null -> says ?: name
        name.contains(says, ignoreCase = true) -> name
        says.contains(name, ignoreCase = true) -> says
        else -> "$says · $name"
    }

    private val DIALOGS = setOf("dialog", "alertdialog", "alert dialog")
    private val BARS = listOf("ProgressBar", "CircularProgressIndicator", "LinearProgressIndicator")
    private val LOADING_IDS = listOf("progress_bar", "loading_indicator")

    /** Packages known to host third-party web browsing on Android. */
    val BROWSER_PACKAGES = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "com.chrome.canary",
        "org.mozilla.firefox",
        "org.mozilla.firefox_beta",
        "org.mozilla.fenix",
        "org.mozilla.focus",
        "com.brave.browser",
        "com.microsoft.emmx",
        "com.opera.browser",
        "com.opera.mini.native",
        "com.sec.android.app.sbrowser",
        "com.duckduckgo.mobile.android",
        "com.vivaldi.browser",
        "com.kiwibrowser.browser",
        "com.talpa.hibrowser",
        "mark.via.gp",
    )

    fun isBrowserPackage(packageName: String): Boolean {
        val pkg = packageName.lowercase()
        return pkg in BROWSER_PACKAGES ||
            pkg.contains("browser") ||
            pkg.contains("chrome") ||
            pkg.contains("firefox") ||
            pkg.contains("fenix")
    }

    /** Maps Chromium/ARIA `roleDescription` / `chromeRole` metadata to iCode's compact element role. */
    fun roleFromMetadata(roleDescription: String?): String? {
        val role = roleDescription?.lowercase()?.trim().orEmpty()
        if (role.isEmpty()) return null
        return when {
            role == "switch" -> "switch"
            role == "checkbox" -> "checkbox"
            role == "radio button" || role == "radiobutton" -> "radio"
            role == "slider" -> "slider"
            role == "link" -> "link"
            role.contains("heading") -> "heading"
            role == "menu item" || role == "menuitem" -> "menu item"
            role == "combobox" || role.contains("pop up button") || role == "listbox" || role == "menu" -> "dropdown"
            role == "button" -> "button"
            role == "graphic" || role == "image" -> "image"
            role == "tab" -> "tab"
            else -> null
        }
    }

    /**
     * Compact structural signature of [screen], used to detect whether an action actually mutated
     * the visible UI (window, keyboard, loading indicator, or listed elements and their bounds/states).
     */
    fun fingerprint(screen: PhoneScreen): String = buildString {
        append(screen.app).append('|').append(screen.title.orEmpty()).append('|')
        append(screen.keyboard).append('|').append(screen.loading).append('|').append(screen.more)
        screen.elements.forEach { el ->
            append('\n')
            append(el.role).append(':').append(el.label).append(':')
            if (el.terminalOutput.isNotEmpty()) append(el.terminalOutput.takeLast(400)).append(':')
            // Ignore transient focus-ring movement on non-editable controls (e.g. tapping a dead button)
            // so no-op detection does not produce false positives when only button focus changed.
            val sigStates = if (el.role == "field" || el.role == "terminal") el.states else el.states.filterNot { it == "focused" }
            append(sigStates.joinToString(",")).append(':')
            append(el.bounds.left).append(',').append(el.bounds.top).append(',').append(el.bounds.right).append(',').append(el.bounds.bottom)
        }
    }

    /** True when [after] visibly differs from [before]. */
    fun changed(before: PhoneScreen?, after: PhoneScreen): Boolean =
        before == null || fingerprint(before) != fingerprint(after)

    /**
     * True when a control transitioned to `"expanded"` after an action without exposing popup options
     * in the accessibility tree, signaling that visual capture should be attached automatically.
     */
    fun expandedWithoutPopup(before: PhoneScreen?, after: PhoneScreen): Boolean {
        if (before == null) return false
        val beforeExpanded = before.elements.count { "expanded" in it.states }
        val afterExpanded = after.elements.count { "expanded" in it.states }
        if (afterExpanded <= beforeExpanded) return false
        return after.elements.size <= before.elements.size + 1
    }
}
