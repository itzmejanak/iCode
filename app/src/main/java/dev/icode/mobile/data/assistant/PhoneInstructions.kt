package dev.icode.mobile.data.assistant

import dev.icode.mobile.domain.AgentPolicy

/** What a model is told of the phone's tools (docs/phone-control-engine.md, 6): only what their own descriptions do not say. */
internal object PhoneInstructions {
    /** For a turn that can see and act on the screen. */
    fun of(seesPictures: Boolean, policy: AgentPolicy): String = buildString {
        appendLine("## The phone")
        appendLine("You can see and operate the user's phone, its apps and browsers, as the user would by hand.")
        appendLine("- Take the shortest way: phone_settings, phone_apps, phone_notifications, phone_media and phone_clipboard need no screen. Then phone_open, straight to the app, link or page. Then phone_act on the screen.")
        appendLine("- $STEPS".takeIf { policy.smartBatching } ?: "- Step-by-step mode is on: one step per call, and look at the screen it returns before the next.")
        appendLine("- $AFTER")
        appendLine("- $REFUSED")
        if (seesPictures) appendLine("- Ask for the picture (phone_see, show=picture) when icons have no name, for maps, canvas and games, or when an act changed nothing you can see. Points of it work in phone_act.")
        appendLine("- $HAND_OVER")
        appendLine("- With your last act, or the last opening, say what the user is to see: finish=\"app\" leaves the app on the screen with your reply as a short note, finish=\"answer\" opens iCode's panel with it.")
    }.trimEnd()

    /** For a turn without phone control. */
    fun withoutScreen(): String = """
        ## The phone (its screen is not available: phone control is off)
        - What works: phone_open, phone_apps, phone_clipboard, phone_settings, phone_notifications, phone_media. To see and act on the screen the user turns on Phone Control in Settings › Assistant › Phone Control.
        - Never guess between apps of the same name (`AMBIGUOUS`): name the package. Say honestly what Android withheld (`BACKGROUND_RESTRICTED`).
    """.trimIndent()

    /** For a coding agent, whose own instructions come first. */
    fun forAgents(names: Collection<String>): String = buildString {
        if ("phone_act" in names) {
            append("On the phone go the shortest way: phone_settings, phone_apps, phone_notifications, phone_media and phone_clipboard need no screen, phone_open goes straight to an app, link or page, phone_act acts on the screen. ")
            append("$STEPS A step says what it does in act: $FORM. $AFTER ")
        }
        append(REFUSED)
    }

    private const val STEPS = "Give phone_act all the steps you can foresee in one call, also on screens still to come: name a control there by its words with find, and use wait with until before what loads."
    private const val FORM = """{"steps":[{"act":"tap","find":"Send"},{"act":"type","find":"Search","text":"tea","submit":true},{"act":"key","key":"home"}]}"""
    private const val AFTER = "phone_act and phone_open return the screen they led to, so do not read it again. An element keeps its number for as long as it exists. What was listed as scrolled past cannot be acted on."
    private const val REFUSED = "A refused or unconfirmed step (`SCREEN_CHANGED` and the rest) comes with the screen as it is now: go on from there, and never do again what is told as done, also after `USER_INTERRUPTED`. " +
        "Never repeat the same failing call. Of several apps with the same name (`AMBIGUOUS`) name the package. Take `PERMISSION_DENIED` and `BACKGROUND_RESTRICTED` as they are, and do not repeat what notifications or the clipboard say unless asked."
    private const val HAND_OVER = "Hand over with phone_hand_over at the boundaries below: say what to do, and wait. Do not hand over what you can do yourself."
}
