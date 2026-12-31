package dev.icode.mobile.domain.phone

/** A step's words as what goes on now — "Tap “Search”" is "Tapping “Search”" — and what kind of act it is (docs/voice-and-phone-control.md). */
object StepWords {
    enum class Act { Open, Touch, Type, Scroll, Look, Wait, Run, Other }

    /**
     * [text] as a person says it: without the numbers a screen's elements have for the model, nor a tool's name as
     * it is written in code. "Tap [2] “Send”" is "Tap “Send”".
     */
    fun plain(text: String): String = text.trim()
        .replace(BARE_INTO, "into field").replace(BARE_TAP) { "${it.groupValues[1]} element" }.replace(INDEX, " ").replace(TOOL_PREFIX, "")
        .let { if (text.trim().any(Char::isWhitespace)) it else it.replace('_', ' ') }
        .replace(SPACES, " ").trim().ifEmpty { text.trim() }

    /** [step] as it is done now; one that begins with no verb known here stays as it is. */
    fun now(step: String): String = verb(step)?.let { VERBS.getValue(it).first + step.trim().removePrefix(it) } ?: step.trim()

    fun act(step: String): Act = verb(step)?.let { VERBS.getValue(it).second } ?: Act.Other

    /** What [step] does, in its first word. */
    fun verb(step: String): String? = step.trim().substringBefore(' ').takeIf(VERBS::containsKey)

    private val BARE_INTO = Regex("""\binto\s+\[\d+](?!\s*[“"])""")
    private val BARE_TAP = Regex("""\b(Tap|Hold)\s+\[\d+](?!\s*[“"])""")
    private val INDEX = Regex("""\s*\[\d+]\s*""")
    private val TOOL_PREFIX = Regex("""\bphone_""", RegexOption.IGNORE_CASE)
    private val SPACES = Regex("""\s{2,}""")
    private val VERBS = mapOf(
        "Open" to ("Opening" to Act.Open),
        "Launch" to ("Launching" to Act.Open),
        "Share" to ("Sharing" to Act.Open),
        "Tap" to ("Tapping" to Act.Touch),
        "Double-tap" to ("Double-tapping" to Act.Touch),
        "Hold" to ("Holding" to Act.Touch),
        "Press" to ("Pressing" to Act.Touch),
        "Choose" to ("Choosing" to Act.Touch),
        "Set" to ("Setting" to Act.Touch),
        "Zoom" to ("Zooming" to Act.Touch),
        "Type" to ("Typing" to Act.Type),
        "Fill" to ("Filling" to Act.Type),
        "Paste" to ("Pasting" to Act.Type),
        "Copy" to ("Copying" to Act.Type),
        "Write" to ("Writing" to Act.Type),
        "Edit" to ("Editing" to Act.Type),
        "Scroll" to ("Scrolling" to Act.Scroll),
        "Swipe" to ("Swiping" to Act.Scroll),
        "Drag" to ("Dragging" to Act.Scroll),
        "Read" to ("Reading" to Act.Look),
        "Look" to ("Looking" to Act.Look),
        "Search" to ("Searching" to Act.Look),
        "Find" to ("Finding" to Act.Look),
        "List" to ("Listing" to Act.Look),
        "Check" to ("Checking" to Act.Look),
        "Inspect" to ("Inspecting" to Act.Look),
        "Wait" to ("Waiting" to Act.Wait),
        "Run" to ("Running" to Act.Run),
        "Install" to ("Installing" to Act.Run),
        "Remove" to ("Removing" to Act.Run),
        "Force-stop" to ("Force-stopping" to Act.Run),
        "Finish" to ("Finishing" to Act.Other),
    )
}
