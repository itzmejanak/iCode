package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.phone.PhoneControlException
import dev.icode.mobile.domain.phone.PhoneStep
import dev.icode.mobile.domain.phone.PhoneTyping
import org.json.JSONObject

/** The phone as it is, never touched: its screen, with a picture or without, one control's whole text, or only what is in front (docs/phone-control-engine.md, 6). */
internal class PhoneSeeTool(
    private val phone: PhoneControl,
    private val internal: PhoneInternalTools,
    private val acting: PhoneActing,
    private val screens: PhoneScreens,
    private val vision: Boolean,
) : AssistantTool {
    override val name = "phone_see"
    override val description = acting.told(
        "Reads the phone's screen: its app, whether it still loads, each visible element with a number, then the fields and buttons further down the page. " +
        "Act on any of them by its number, without scrolling there first; an element keeps its number for as long as it exists. phone_act and phone_open give the screen back themselves, so this is for the first look, for waiting, and for more than they show.",
    )
    override val parameters = listOf(
        AssistantParameter(
            "show",
            (if (vision) "screen (default); picture: also a picture with the numbers in it, for icons, maps, canvas and layout; " else "screen (default); ") + "app: only which app and activity are in front, and whether the phone is locked",
            AssistantParameterType.Choice(if (vision) listOf(SCREEN, PICTURE, APP) else listOf(SCREEN, APP)),
            required = false,
        ),
        AssistantParameter("until", "Wait until these words are on the screen, then read it", required = false),
        AssistantParameter("seconds", "How long to wait, 1 to 10: at most, with until (default 5); that long, without", AssistantParameterType.Integer, required = false),
        AssistantParameter("element", "Read all that this one element says, where the screen shows it shortened", AssistantParameterType.Integer, required = false),
    )
    override val kind = AssistantToolKind.Read

    override fun summary(arguments: JSONObject): String {
        val until = arguments.optString("until").trim()
        return when {
            until.isNotEmpty() -> "Wait for “${until.take(SHORT)}”"
            arguments.optInt("seconds") > 0 -> "Wait ${arguments.optInt("seconds").coerceIn(1, MOST_SECONDS)}s"
            arguments.optString("show") == APP -> "Check foreground app"
            arguments.optString("show") == PICTURE -> "Look at the screen"
            else -> "Read the screen"
        }
    }

    override fun ready() = acting.ready()

    override suspend fun run(arguments: JSONObject): String = acting.guarded {
        internal.checkRoute(name, arguments)
        val show = arguments.textOrNull("show")?.trim()?.lowercase() ?: SCREEN
        if (show !in setOf(SCREEN, PICTURE, APP)) throw AssistantToolException("show is screen, picture or app")
        val waited = waited(arguments)
        val element = if (arguments.has("element") && !arguments.isNull("element")) arguments.optInt("element", -1) else null
        val seen = when {
            element != null -> whole(element)
            show == APP -> front()
            else -> screens.read(picture = show == PICTURE)
        }
        if (waited == null) seen else "$waited\n\n$seen"
    }

    /** What was waited for, and whether it came; null when nothing was to be. */
    private suspend fun waited(arguments: JSONObject): String? {
        val seconds = if (arguments.has("seconds") && !arguments.isNull("seconds")) arguments.optInt("seconds", -1) else null
        if (seconds != null && seconds !in 1..MOST_SECONDS) throw AssistantToolException("seconds must be between 1 and $MOST_SECONDS")
        val words = arguments.textOrNull("until") ?: return seconds?.let { phone.waitFor(it) }
        if (phone.latest == null) phone.screen()
        val report = phone.runSteps(listOf(PhoneStep.Until(words, seconds ?: UNTIL_SECONDS)))
        if (report.interrupted) return report.format()
        return report.stoppedReason?.substringAfter(": ") ?: report.steps.joinToString("\n")
    }

    private suspend fun whole(element: Int): String {
        if (phone.latest == null) phone.screen()
        val text = phone.textOf(element) ?: throw AssistantToolException("[$element] is a password: it is not read")
        val left = text.length - MOST_TEXT
        return "[$element] says, in full (${text.length} characters):\n${text.take(MOST_TEXT)}" + when {
            left > 0 -> "\n(and $left characters more: copy and paste in phone_act take all of it)"
            PhoneTyping.cut(text) -> "\n(A browser shows no more than this of a long text: copy and paste in phone_act take all of it)"
            else -> ""
        }
    }

    private suspend fun front(): String = try {
        phone.foreground().format()
    } catch (error: PhoneControlException) {
        throw AssistantToolException(error.message ?: error.error.format())
    }

    private companion object {
        const val SCREEN = "screen"
        const val PICTURE = "picture"
        const val APP = "app"
        const val MOST_SECONDS = 10
        const val UNTIL_SECONDS = 5
        const val MOST_TEXT = 20_000
        const val SHORT = 40
    }
}
