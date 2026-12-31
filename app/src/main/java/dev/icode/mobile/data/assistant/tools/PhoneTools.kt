package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.*
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.data.phone.PhoneGestures
import dev.icode.mobile.domain.*
import dev.icode.mobile.domain.phone.*
import org.json.JSONObject

/**
 * The tools that see and operate the phone (docs/voice-and-phone-control.md), offered while phone control
 * is on. Reading never asks; an act asks about the app it is in ([AssistantPlaceActor]). The last act of
 * a reply reads the settled screen into its own result, verifies whether the UI changed, and attaches a
 * Set-of-Mark picture whenever visual grounding is requested or needed for recovery.
 */
internal class PhoneTools(
    private val phone: PhoneControl,
    private val step: AssistantStep,
    private val batchCapacity: PhoneBatchCapacity = PhoneBatchCapacity.Auto,
    private val policy: () -> AgentPolicy = { AgentPolicy() },
) {
    private val internal = PhoneInternalTools(phone, step, policy)
    private val screens = PhoneScreens(phone, step)
    private val acting = PhoneActing(phone, step, internal, screens)

    init { phone.resetTurnApp() }

    /**
     * While phone control is off: those that work without it, and the three that are enough for a job to go on in the
     * turn that asked for it ([PhoneActing.ready]). A coding agent gets no others before its next message.
     */
    fun whileOff(includeVision: Boolean = true): List<AssistantTool> = internal.readyTools() + all(includeVision).filter { it.name in ASKING }

    fun all(includeVision: Boolean = true): List<AssistantTool> = buildList {
        addAll(internal.all())
        add(Read("phone_screen", "Reads the phone's screen now: its app, loading state, and each visible element numbered, then the fields and buttons further down the page: act on those by number too, without scrolling. An element keeps its number for as long as it exists; one that is not listed any more cannot be acted on.", picture = false))
        if (includeVision) add(Read("phone_look", "Reads the screen with a Set-of-Mark picture (numbered boxes matching element numbers) for icons, custom JS controls, canvas, maps, or layout.", picture = true))
        add(Act("phone_open_app", "Opens an app by its name, straight from its launch intent — faster than the launcher's pages.", listOf(text("name", "The app's name, as the launcher shows it"), PhoneBatchTools.finishParam)) { a -> phone.openApp(a.text("name")) })
        add(
            Act(
                "phone_open",
                "Opens a link (web, tel:, sms:, mailto:, geo:, market:) in the app that opens it, or a Settings page by its name (Wi-Fi, Bluetooth, Display, Sound, Battery, Apps, Storage, Location, Notifications…), or an app's App info page.",
                listOf(text("link", "A link to open", required = false), text("settings", "A Settings page's name", required = false), text("app", "With settings: the app whose App info page opens", required = false), PhoneBatchTools.finishParam),
            ) { a ->
                // The new phone_open has it, and it asks for less: it must not open anything here.
                if (a.has("check")) throw AssistantToolException("phone_open has no “check” here")
                a.textOrNull("link")?.let { phone.openLink(it) } ?: phone.openSettings(a.textOrNull("settings") ?: "App info", a.textOrNull("app"))
            },
        )
        val tapParams = buildList {
            add(int("element", "The element's number", required = !includeVision))
            if (includeVision) { add(int("x", "A point of the picture", required = false)); add(int("y", "A point of the picture", required = false)) }
            add(flag("hold", "A long press")); add(flag("double_tap", "A double tap")); add(PhoneBatchTools.finishParam)
        }
        add(Act("phone_tap", if (includeVision) "Taps an element by its number (works on buttons, links, JS/web controls too); long press with hold, double tap with double_tap. Or tap a point (x, y) of the last picture." else "Taps an element by its number (works on buttons, links, JS/web controls too); long press with hold, double tap with double_tap.", tapParams) { a -> tap(a) })
        val typeParams = buildList {
            add(text("text", "The text")); add(int("element", "The field's number (omit for focused field)", required = false))
            if (includeVision) { add(int("x", "Optional picture x to tap before typing", required = false)); add(int("y", "Optional picture y to tap before typing", required = false)) }
            add(flag("replace", "Replace existing text (default true); false types over what is selected, or else after the text")); add(flag("submit", "Then press the keyboard's action or Enter")); add(PhoneBatchTools.finishParam)
        }
        add(Act("phone_type", "Types text into a field or terminal by its number or into whichever input is already focused; submit presses the keyboard's action or Enter.", typeParams) { a -> type(a) })
        add(Act("phone_fill", "Fills visible form fields locally (active capacity: up to ${batchCapacity.maxFields}; optional tap_after), aborting immediately on any unexpected dialog or refusal, then returns the settled screen.", PhoneBatchTools.fillParams(batchCapacity)) { a -> PhoneBatchTools.runFill(phone, a) })
        add(Act("phone_actions", "Runs an ordered sequence of predictable steps locally (active capacity: up to ${batchCapacity.maxSteps}) with automatic surprise guards: aborts immediately and returns the live screen if any unexpected dialog, modal, error, or window switch appears.", PhoneBatchTools.actionsParams(batchCapacity)) { a -> PhoneBatchTools.runActions(phone, a) })
        add(
            Act(
                "phone_scroll",
                "Scrolls or swipes an element (webpage, list, wheel picker, or carousel) by its number, or the screen without one. Use distance=\"small\" for fine 1-2 tick picker nudges, \"large\" for fast traversal, and count (1..5) to repeat in one call.",
                PhoneBatchTools.scrollParams,
            ) { a ->
                val dir = direction(a.text("direction")); val dist = PhoneBatchTools.parseDistance(a); val cnt = PhoneBatchTools.parseCount(a)
                val captureAlong = if (a.has("capture_along")) a.flag("capture_along") else (cnt > 1 || dist == PhoneScrollDistance.Large)
                val el = if (a.has("element")) a.number("element") else null
                if (captureAlong) phone.scrollWithCapture(el, dir, dist, cnt)
                else if (el != null) phone.act(el, PhoneAct.Scroll(dir, dist, cnt)) else phone.swipe(dir, dist, cnt)
            },
        )
        add(
            Act(
                "phone_drag",
                if (includeVision) "Sets a slider element by percent (0..100), swipes an element by direction (for wheels/carousels), or drags between picture points (x1, y1) -> (x2, y2)." else "Sets a slider element by percent (0..100), or swipes an element by direction (for wheels/carousels).",
                PhoneBatchTools.dragParams(includeVision),
            ) { a -> drag(a) },
        )
        if (includeVision) {
            add(Act("phone_pinch", "Two-finger pinch zoom around (x, y) of the last picture: scale > 1 zooms in (e.g. 2.0), scale < 1 zooms out (e.g. 0.5).", listOf(int("x", "Center x in picture pixels"), int("y", "Center y in picture pixels"), numberParam("scale", "Zoom factor: >1 in, <1 out"))) { a -> pinch(a) })
        }
        add(Act("phone_key", "Presses an Android key (back, home, recents, notifications, quick settings) or editor/browser key (enter, tab, escape, backspace, select all, copy, paste, up, down, left, right, refresh, address bar).", listOf(text("key", "Key name"), PhoneBatchTools.finishParam)) { a -> phone.key(key(a.text("key"))) })
        add(Wait()); add(PhoneHandOverTool(phone, step, acting, screens)); add(Done())
    }

    private inner class Read(override val name: String, description: String, private val picture: Boolean) : AssistantTool {
        override val description = acting.told(description)
        override val parameters = emptyList<AssistantParameter>()
        override val kind = AssistantToolKind.Read

        override fun summary(arguments: JSONObject) = if (picture) "Look at the screen" else "Read the screen"

        override fun ready() = acting.ready()

        override suspend fun run(arguments: JSONObject): String = acting.guarded { internal.checkRoute(name, arguments); screens.read(picture) }
    }

    private inner class Wait : AssistantTool {
        override val name = "phone_wait"
        override val description = "Waits 1 to 10 seconds for a webpage or animation to finish loading, then reads the screen."
        override val parameters = listOf(int("seconds", "Seconds to wait (1..10, default 2)", required = false))
        override val kind = AssistantToolKind.Read

        override fun summary(arguments: JSONObject) = "Wait ${arguments.optInt("seconds", 2).coerceIn(1, 10)}s"

        override fun ready() = acting.ready()

        override suspend fun run(arguments: JSONObject): String = acting.guarded {
            internal.checkRoute(name, arguments)
            val secs = if (arguments.has("seconds") && !arguments.isNull("seconds")) arguments.optInt("seconds", -1) else 2
            if (secs !in 1..10) throw AssistantToolException("seconds must be between 1 and 10")
            "${phone.waitFor(secs)}\n\n${screens.read()}"
        }
    }

    private inner class Act(
        override val name: String,
        description: String,
        override val parameters: List<AssistantParameter>,
        private val act: suspend (JSONObject) -> String,
    ) : AssistantTool, AssistantPlaceActor {
        override val description = acting.told(description)
        override val kind = AssistantToolKind.Change
        override val buildsOn = ON_THE_PHONE

        override fun summary(arguments: JSONObject): String = PhoneSummaries.of(name, arguments, phone.latest)

        override fun place(arguments: JSONObject): AssistantElsewhere? = runCatching {
            // An app is opened without a question: the first act inside it asks.
            if (name == "phone_open_app") return@runCatching null
            (PhoneSummaries.app(name, arguments, phone.latest)?.let { (label, packageName) -> (label ?: phone.label(packageName)) to packageName } ?: phone.appInFront?.let { phone.label(it) to it })?.let { (label, packageName) -> AssistantElsewhere(label, AssistantPermissions.appRoot(packageName), AssistantElsewhere.Kind.App) }
        }.getOrNull()

        override fun ready() = acting.ready()

        override suspend fun run(arguments: JSONObject): String =
            acting.run(name, arguments, summary(arguments), changes = name in CHANGE_EXPECTING, pictured = { web -> web && name == "phone_open" && arguments.has("link") }, act = act)
    }

    private inner class Done : AssistantTool {
        override val name = "phone_done"
        override val description = "Says what the user sees when you finish working on the phone: \"app\" leaves the app on screen with your reply as a short note, for a result " +
            "on screen (a video playing, a message sent, a setting changed); \"answer\" opens iCode's panel with your reply, for something to read. Call it once, before your last reply."
        override val parameters = listOf(text("show", "app or answer"))
        override val kind = AssistantToolKind.Read
        override val buildsOn = ON_THE_PHONE

        override fun summary(arguments: JSONObject) = "Finish on the phone"

        override suspend fun run(arguments: JSONObject): String = acting.guarded {
            val word = arguments.text("show").trim()
            val what = PhoneFinish.entries.firstOrNull { it.name.equals(word, ignoreCase = true) } ?: throw AssistantToolException("show is app or answer")
            phone.finish(what)
            if (what == PhoneFinish.App) "When you finish, the user sees the app, with your reply as a short note." else "When you finish, the user sees your reply in iCode's panel."
        }
    }

    private suspend fun tap(arguments: JSONObject): String {
        val hold = arguments.flag("hold")
        val doubleTap = arguments.flag("double_tap")
        if (arguments.has("element")) return phone.act(arguments.number("element"), PhoneAct.Tap(hold = hold, doubleTap = doubleTap))
        if (!arguments.has("x") || !arguments.has("y")) throw AssistantToolException("Give an element's number, or x and y of the picture")
        val (x, y) = screens.point(arguments.optInt("x"), arguments.optInt("y"))
        return phone.tapAt(x, y, hold = hold, doubleTap = doubleTap)
    }

    private suspend fun type(arguments: JSONObject): String {
        val text = arguments.text("text")
        val replace = !arguments.has("replace") || arguments.flag("replace")
        val submit = arguments.flag("submit")
        if (arguments.has("element")) return phone.act(arguments.number("element"), PhoneAct.Type(text, replace = replace, submit = submit))
        if (arguments.has("x") && arguments.has("y")) {
            val (x, y) = screens.point(arguments.optInt("x"), arguments.optInt("y"))
            phone.tapAt(x, y)
        }
        return phone.typeFocused(text, replace = replace, submit = submit)
    }

    private suspend fun drag(arguments: JSONObject): String {
        if (arguments.has("element")) {
            val dirWord = arguments.optString("direction").trim()
            if (dirWord.isNotEmpty()) return phone.act(arguments.number("element"), PhoneAct.Scroll(direction(dirWord), PhoneBatchTools.parseDistance(arguments)))
            val percent = arguments.optInt("percent", -1)
            if (percent !in 0..100) throw AssistantToolException("Give percent (0..100) for a slider, or direction (up/down/left/right) to swipe an element")
            return phone.act(arguments.number("element"), PhoneAct.Progress(percent / 100f))
        }
        if (!arguments.has("x1") || !arguments.has("y1") || !arguments.has("x2") || !arguments.has("y2")) {
            throw AssistantToolException("Give element with percent/direction, or x1, y1, x2, y2 of the picture")
        }
        val (x1, y1) = screens.point(arguments.optInt("x1"), arguments.optInt("y1"))
        val (x2, y2) = screens.point(arguments.optInt("x2"), arguments.optInt("y2"))
        val duration = arguments.optLong("duration_ms", PhoneGestures.SWIPE_MILLIS)
        val holdStart = if (arguments.flag("hold_start")) PhoneGestures.HOLD_MILLIS else 0L
        return phone.drag(x1, y1, x2, y2, durationMillis = duration, holdStartMillis = holdStart)
    }

    private suspend fun pinch(arguments: JSONObject): String {
        val (x, y) = screens.point(arguments.optInt("x"), arguments.optInt("y"))
        val scale = arguments.optDouble("scale", 1.0).toFloat()
        if (scale <= 0f || scale == 1f) throw AssistantToolException("Give a scale > 1 to zoom in or < 1 to zoom out")
        return phone.pinch(x, y, scale)
    }

    private fun direction(word: String): PhoneDirection =
        PhoneDirection.entries.firstOrNull { it.name.equals(word.trim(), ignoreCase = true) }
            ?: throw AssistantToolException("A direction is up, down, left or right")

    private fun key(word: String): PhoneKey =
        PhoneKey.entries.firstOrNull { it.word.equals(word.trim().replace('_', ' '), ignoreCase = true) }
            ?: throw AssistantToolException("Unknown key \"$word\": use back, home, recents, enter, tab, escape, backspace, select all, copy, paste, refresh, address bar, or arrow keys")

    private fun JSONObject.number(name: String): Int {
        if (!has(name) || isNull(name)) throw AssistantToolException("Missing the “$name” argument")
        return optInt(name, -1).takeIf { it > 0 } ?: throw AssistantToolException("“$name” is an element's number")
    }

    companion object {
        private val ASKING = setOf("phone_screen", "phone_actions", "phone_hand_over")
        private val CHANGE_EXPECTING = setOf("phone_tap", "phone_scroll", "phone_drag", "phone_pinch", "phone_type", "phone_fill", "phone_actions", "phone_key")

        private fun text(name: String, description: String, required: Boolean = true) = AssistantParameter(name, description, AssistantParameterType.Text, required)
        private fun int(name: String, description: String, required: Boolean = true) = AssistantParameter(name, description, AssistantParameterType.Integer, required)
        private fun numberParam(name: String, description: String, required: Boolean = true) = AssistantParameter(name, description, AssistantParameterType.Number, required)
        private fun flag(name: String, description: String) = AssistantParameter(name, description, AssistantParameterType.Boolean, required = false)
    }
}
