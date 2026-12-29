package dev.icode.mobile.domain.phone

// The phone's screen as the assistant reads it (docs/voice-and-phone-control.md): Android's accessibility
// tree, platform-free, turned into numbered elements and the text the model reads.

/** A rectangle on the screen, in pixels. */
data class PhoneBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val empty: Boolean get() = right <= left || bottom <= top
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val area: Long get() = width.toLong() * height.toLong()
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2

    /** The overlap of this rectangle with [other]; [empty] when they do not meet. */
    fun intersect(other: PhoneBounds): PhoneBounds = PhoneBounds(
        left = maxOf(left, other.left),
        top = maxOf(top, other.top),
        right = minOf(right, other.right),
        bottom = minOf(bottom, other.bottom),
    )

    fun contains(x: Int, y: Int): Boolean = !empty && x in left..right && y in top..bottom
}

/** One view as accessibility reports it: what the screen's text is made from. */
data class PhoneNode(
    /** Its class, `android.widget.Switch`: what its role is read from. */
    val className: String = "",
    val text: String? = null,
    /** What it says to a screen reader: an icon's only label. */
    val description: String? = null,
    /** What more it says of itself: where Chrome keeps the name of a field, a choice or a checkbox. */
    val supplement: String? = null,
    /** An empty field's prompt. */
    val hint: String? = null,
    /** `com.whatsapp:id/send`: its resource name, a label of last resort. */
    val viewId: String? = null,
    /** Web/ARIA role metadata from `AccessibilityNodeInfo.extras` (e.g. Chromium `chromeRole`/`roleDescription`). */
    val roleDescription: String? = null,
    val bounds: PhoneBounds = PhoneBounds(0, 0, 0, 0),
    val clickable: Boolean = false,
    val longClickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checkable: Boolean = false,
    val checked: Boolean = false,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    val focusable: Boolean = false,
    val focused: Boolean = false,
    /** True when `actionList` advertises `ACTION_CLICK` even if `isClickable` is false. */
    val supportsClick: Boolean = false,
    /** True when `actionList` advertises `ACTION_SET_TEXT` even if `isEditable` is false. */
    val supportsSetText: Boolean = false,
    /** True when `actionList` advertises `ACTION_SET_PROGRESS` (sliders / `<input type="range">`). */
    val supportsProgress: Boolean = false,
    /** Normalized slider value `0f..1f` when `rangeInfo` is present. */
    val progress: Float? = null,
    /** Non-null when `actionList` advertises `ACTION_COLLAPSE` (`true`) or `ACTION_EXPAND` (`false`). */
    val expanded: Boolean? = null,
    /** True for a visible browser/page loading indicator. */
    val loading: Boolean = false,
    /** A dialog a page draws in its own window. */
    val dialog: Boolean = false,
    /** A password field: its text is never read out. */
    val password: Boolean = false,
    /** On screen now; one that is not is left out, with what is under it. */
    val visible: Boolean = true,
    val children: List<PhoneNode> = emptyList(),
    /** Original index within parent's AccessibilityNodeInfo child list (-1 falls back to list index). */
    val childIndex: Int = -1,
)

/** A window on the screen: an app's, a system one (the notification shade), or the keyboard. */
data class PhoneWindow(
    val kind: Kind,
    /** The package that drew it. */
    val app: String,
    /** Its title as Android reports it: the app's label, a dialog's title. */
    val title: String?,
    val active: Boolean,
    val root: PhoneNode?,
    val bounds: PhoneBounds? = null,
) {
    enum class Kind { App, System, Keyboard, Overlay }
}

/** What an element can be asked to do. */
enum class PhoneAbility(val word: String) {
    Tap("tap"),
    Hold("hold"),
    Type("type"),
    Scroll("scroll"),
    Slide("slide"),
}

/** An element the model names by its [number], which is its own for as long as it exists ([PhoneNumbers]). */
data class PhoneElement(
    val number: Int,
    /** "button", "switch", "field"… */
    val role: String,
    /** What it says, shortened; "" for one that says nothing (a list). */
    val label: String,
    /** "on", "off", "selected", "disabled", "focused", "password". */
    val states: List<String>,
    val abilities: Set<PhoneAbility>,
    val bounds: PhoneBounds,
    /** The package of the window it is in. */
    val app: String,
    /** Where it is: the window's index on the screen, then each child's index from its root. */
    val path: List<Int>,
    /** True when the element lives inside a WebView / browser web-document subtree. */
    val inWeb: Boolean = false,
    /** True when the element is a custom canvas terminal-emulator view (Termux, MT Manager, etc.). */
    val terminal: Boolean = false,
    /** Multi-line terminal viewport tail when exposed by accessibility; empty for opaque canvases. */
    val terminalOutput: String = "",
    val viewId: String? = null,
    val className: String = "",
)

/** The screen as read once: its number, the app in front, and its elements. */
data class PhoneScreen(
    /** Each read has its own. */
    val id: Int,
    /** The package in front. */
    val app: String,
    /** Its window's title. */
    val title: String?,
    val elements: List<PhoneElement>,
    val keyboard: Boolean,
    /** What the app reports further down than it is scrolled, and further up, numbered like the rest ([PhoneBeyond]). */
    val below: List<PhoneElement> = emptyList(),
    val above: List<PhoneElement> = emptyList(),
    /** Elements past [PhoneReading.MAX_ELEMENTS] not listed. */
    val more: Int = 0,
    /** True when the foreground screen is a browser or contains a visible web document. */
    val web: Boolean = false,
    /** True when a browser/page loading indicator is visible. */
    val loading: Boolean = false,
    /** Screen size in pixels when read on a device; 0 when unknown. */
    val displayWidth: Int = 0,
    val displayHeight: Int = 0,
    /** Monotonic structural snapshot version captured when this screen was read (#83). */
    val snapshotVersion: Long = 0L,
) {
    /** True when any visible element on screen is a terminal emulator view. */
    val hasTerminal: Boolean get() = elements.any { it.terminal }

    /** True when a terminal canvas is on screen but exposed zero readable text to accessibility. */
    val hasOpaqueTerminal: Boolean get() = elements.any { it.terminal && it.terminalOutput.isBlank() }

    /** What is not in view and comes when the page is scrolled. */
    val beyond: List<PhoneElement> get() = above + below

    /** What has [number], in view or beyond it. */
    fun element(number: Int): PhoneElement? = elements.firstOrNull { it.number == number } ?: beyond.firstOrNull { it.number == number }

    /** The smallest listed element whose visible bounds contain ([x], [y]), or null. */
    fun elementAt(x: Int, y: Int): PhoneElement? =
        elements.filter { it.bounds.contains(x, y) }.minByOrNull { it.bounds.area }
}
