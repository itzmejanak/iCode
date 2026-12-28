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
    init { phone.resetTurnApp() }
    fun all(includeVision: Boolean = true): List<AssistantTool> = buildList {
        addAll(internal.all())
        add(Read("phone_screen", "Reads the phone's screen now: its app, loading state, and each visible element numbered. Numbers are good for this screen only.", picture = false))
        if (includeVision) add(Read("phone_look", "Reads the screen with a Set-of-Mark picture (numbered boxes matching element numbers) for icons, custom JS controls, canvas, maps, or layout.", picture = true))
        add(Act("phone_open_app", "Opens an app by its name, straight from its launch intent — faster than the launcher's pages.", listOf(text("name", "The app's name, as the launcher shows it"), PhoneBatchTools.finishParam)) { a -> phone.openApp(a.text("name")) })
        add(
            Act(
                "phone_open",
                "Opens a link (web, tel:, sms:, mailto:, geo:, market:) in the app that opens it, or a Settings page by its name (Wi-Fi, Bluetooth, Display, Sound, Battery, Apps, Storage, Location, Notifications…), or an app's App info page.",
                listOf(text("link", "A link to open", required = false), text("settings", "A Settings page's name", required = false), text("app", "With settings: the app whose App info page opens", required = false), PhoneBatchTools.finishParam),
            ) { a -> a.textOrNull("link")?.let { phone.openLink(it) } ?: phone.openSettings(a.textOrNull("settings") ?: "App info", a.textOrNull("app")) },
        )
        val tapParams = buildList {
            add(int("element", "The element's number", required = !includeVision))
            if (includeVision) { add(int("x", "A point of the picture", required = false)); add(int("y", "A point of the picture", required = false)) }
            add(flag("hold", "A long press")); add(flag("double_tap", "A double tap")); add(PhoneBatchTools.snapshotVersionParam); add(PhoneBatchTools.finishParam)
        }
        add(Act("phone_tap", if (includeVision) "Taps an element by its number (works on buttons, links, JS/web controls too); long press with hold, double tap with double_tap. Or tap a point (x, y) of the last picture." else "Taps an element by its number (works on buttons, links, JS/web controls too); long press with hold, double tap with double_tap.", tapParams) { a -> tap(a) })
        val typeParams = buildList {
            add(text("text", "The text")); add(int("element", "The field's number (omit for focused field)", required = false))
            if (includeVision) { add(int("x", "Optional picture x to tap before typing", required = false)); add(int("y", "Optional picture y to tap before typing", required = false)) }
            add(flag("replace", "Replace existing text (default true)")); add(flag("submit", "Then press the keyboard's action or Enter")); add(PhoneBatchTools.snapshotVersionParam); add(PhoneBatchTools.finishParam)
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
                val el = if (a.has("element")) a.number("element") else null; val expected = PhoneBatchTools.parseSnapshotVersion(a)
                if (captureAlong) phone.scrollWithCapture(el, dir, dist, cnt, expected)
                else if (el != null) phone.act(el, PhoneAct.Scroll(dir, dist, cnt), expected) else phone.swipe(dir, dist, cnt, expected)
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
            add(Act("phone_pinch", "Two-finger pinch zoom around (x, y) of the last picture: scale > 1 zooms in (e.g. 2.0), scale < 1 zooms out (e.g. 0.5).", listOf(int("x", "Center x in picture pixels"), int("y", "Center y in picture pixels"), numberParam("scale", "Zoom factor: >1 in, <1 out"), PhoneBatchTools.snapshotVersionParam)) { a -> pinch(a) })
        }
        add(Act("phone_key", "Presses an Android key (back, home, recents, notifications, quick settings) or editor/browser key (enter, tab, escape, backspace, select all, copy, paste, up, down, left, right, refresh, address bar).", listOf(text("key", "Key name"), PhoneBatchTools.snapshotVersionParam, PhoneBatchTools.finishParam)) { a -> phone.key(key(a.text("key")), PhoneBatchTools.parseSnapshotVersion(a)) })
        add(Wait()); add(HandOver()); add(Done())
    }

    private inner class Read(override val name: String, override val description: String, private val picture: Boolean) : AssistantTool {
        override val parameters = emptyList<AssistantParameter>()
        override val kind = AssistantToolKind.Read

        override fun summary(arguments: JSONObject) = if (picture) "Look at the screen" else "Read the screen"

        override suspend fun run(arguments: JSONObject): String = guarded { internal.checkRoute(name, arguments); screen(picture = picture) }
    }

    private inner class Wait : AssistantTool {
        override val name = "phone_wait"
        override val description = "Waits 1 to 10 seconds for a webpage or animation to finish loading, then reads the screen."
        override val parameters = listOf(int("seconds", "Seconds to wait (1..10, default 2)", required = false))
        override val kind = AssistantToolKind.Read

        override fun summary(arguments: JSONObject) = "Wait ${arguments.optInt("seconds", 2).coerceIn(1, 10)}s"

        override suspend fun run(arguments: JSONObject): String = guarded {
            internal.checkRoute(name, arguments)
            val secs = if (arguments.has("seconds") && !arguments.isNull("seconds")) arguments.optInt("seconds", -1) else 2
            if (secs !in 1..10) throw AssistantToolException("seconds must be between 1 and 10")
            "${phone.waitFor(secs)}\n\n${screen(picture = false)}"
        }
    }

    private inner class Act(
        override val name: String,
        override val description: String,
        override val parameters: List<AssistantParameter>,
        private val act: suspend (JSONObject) -> String,
    ) : AssistantTool, AssistantPlaceActor {
        override val kind = AssistantToolKind.Change

        override fun summary(arguments: JSONObject): String = PhoneSummaries.of(name, arguments, phone.latest)

        override fun place(arguments: JSONObject): AssistantElsewhere? = runCatching {
            (
                PhoneSummaries.app(name, arguments, phone.latest)?.let { (label, packageName) -> (label ?: phone.label(packageName)) to packageName }
                    ?: if (name == "phone_open_app") phone.appNamed(arguments.optString("name")) else null
                )?.let { (label, packageName) -> AssistantElsewhere(label, AssistantPermissions.appRoot(packageName), AssistantElsewhere.Kind.App) }
        }.getOrNull()

        override suspend fun run(arguments: JSONObject): String = guarded {
            internal.narrateAndAudit(name, arguments, summary(arguments)) {
                phone.clear()
                val before = phone.latest
                val done = act(arguments)
                PhoneBatchTools.applyFinish(phone, arguments)
                val last = step.current?.let { step.lastOf(it.id, ACTS) } != false
                if (!last) return@narrateAndAudit done
                var after = phone.screen(settle = false)
                var diff = PhoneDiff.summarize(before, after)
                if (before != null && !after.hasOpaqueTerminal && name in CHANGE_EXPECTING && !diff.changed) {
                    after = phone.recheckScreen()
                    diff = PhoneDiff.summarize(before, after)
                }
                val unchanged = before != null && !after.hasOpaqueTerminal && name in CHANGE_EXPECTING && !diff.changed
                val opaquePopup = PhoneWeb.expandedWithoutPopup(before, after)
                val autoLook = step.seesPictures && (after.elements.isEmpty() || unchanged || opaquePopup || (after.web && name == "phone_open" && arguments.has("link")))
                val notice = when {
                    unchanged -> PhoneBatchTools.unchangedHint(step.seesPictures)
                    opaquePopup -> "\n(Note: a dropdown expanded without exposing options in the tree — check the attached picture and tap the desired option by x, y.)"
                    diff.line.isNotEmpty() -> "\n${diff.line}"
                    else -> ""
                }
                "$done$notice\n\n${formatScreen(after, picture = autoLook)}"
            }
        }
    }

    private inner class HandOver : AssistantTool {
        override val name = "phone_hand_over"
        override val description = "Hands a step to the user — a password, a payment, a CAPTCHA, a permission dialog, or a view Android withholds — and waits until they tap Done."
        override val parameters = listOf(text("reason", "What the user should do, in one sentence"))
        override val kind = AssistantToolKind.Read

        override fun summary(arguments: JSONObject) = "Hand over: ${arguments.optString("reason").take(SUMMARY)}"

        override suspend fun run(arguments: JSONObject): String = guarded {
            step.handOver(arguments.text("reason"))
            "The user says they are done.\n\n${screen(picture = false)}"
        }
    }

    private inner class Done : AssistantTool {
        override val name = "phone_done"
        override val description = "Says what the user sees when you finish working on the phone: \"app\" leaves the app on screen with your reply as a short note, for a result " +
            "on screen (a video playing, a message sent, a setting changed); \"answer\" opens iCode's panel with your reply, for something to read. Call it once, before your last reply."
        override val parameters = listOf(text("show", "app or answer"))
        override val kind = AssistantToolKind.Read

        override fun summary(arguments: JSONObject) = "Finish on the phone"

        override suspend fun run(arguments: JSONObject): String = guarded {
            val word = arguments.text("show").trim()
            val what = PhoneFinish.entries.firstOrNull { it.name.equals(word, ignoreCase = true) } ?: throw AssistantToolException("show is app or answer")
            phone.finish(what)
            if (what == PhoneFinish.App) "When you finish, the user sees the app, with your reply as a short note." else "When you finish, the user sees your reply in iCode's panel."
        }
    }

    private suspend fun screen(picture: Boolean): String = formatScreen(phone.screen(), picture)

    private suspend fun formatScreen(screen: PhoneScreen, picture: Boolean): String {
        val text = PhoneReading.text(screen)
        val opaqueTerminal = screen.hasOpaqueTerminal
        val needsPicture = picture || screen.elements.isEmpty() || opaqueTerminal
        if (!needsPicture) {
            lastShot = null
            return text
        }
        if (!step.seesPictures) {
            lastShot = null
            return when {
                opaqueTerminal -> "$text\n\n(Terminal output is drawn on a canvas with no accessibility text, and this model cannot see pictures.)"
                picture -> "$text\n\n(This model does not see pictures: the text is all there is.)"
                else -> text
            }
        }
        val shot = when (val captured = phone.capture(marked = screen.elements.isNotEmpty(), highDetail = screen.hasTerminal || opaqueTerminal)) {
            is dev.icode.mobile.data.phone.PhoneCaptureResult.Success -> captured.shot
            is dev.icode.mobile.data.phone.PhoneCaptureResult.Failed -> {
                lastShot = null
                return "$text\n\n(Android gave no picture: ${captured.reason}.)"
            }
        }
        step.leave(AssistantPicture(shot.jpeg))
        lastShot = shot
        val terminalHint = if (opaqueTerminal) " Terminal output is drawn on a canvas without accessibility text: read it directly from the picture." else ""
        return "$text\n\nA picture of the screen, ${shot.width}×${shot.height} (numbered boxes match the elements above), goes with this result: tap by element number or picture x, y.$terminalHint"
    }

    private suspend fun tap(arguments: JSONObject): String {
        val hold = arguments.flag("hold")
        val doubleTap = arguments.flag("double_tap")
        val expected = PhoneBatchTools.parseSnapshotVersion(arguments)
        if (arguments.has("element")) return phone.act(arguments.number("element"), PhoneAct.Tap(hold = hold, doubleTap = doubleTap), expected)
        if (!arguments.has("x") || !arguments.has("y")) throw AssistantToolException("Give an element's number, or x and y of the picture")
        val (x, y) = picturePoint(arguments.optInt("x"), arguments.optInt("y"))
        return phone.tapAt(x, y, hold = hold, doubleTap = doubleTap, expectedVersion = expected)
    }

    private suspend fun type(arguments: JSONObject): String {
        val text = arguments.text("text")
        val replace = !arguments.has("replace") || arguments.flag("replace")
        val submit = arguments.flag("submit")
        val expected = PhoneBatchTools.parseSnapshotVersion(arguments)
        if (arguments.has("element")) return phone.act(arguments.number("element"), PhoneAct.Type(text, replace = replace, submit = submit), expected)
        if (arguments.has("x") && arguments.has("y")) {
            val (x, y) = picturePoint(arguments.optInt("x"), arguments.optInt("y"))
            phone.tapAt(x, y, expectedVersion = expected)
        }
        return phone.typeFocused(text, replace = replace, submit = submit, expectedVersion = expected)
    }

    private suspend fun drag(arguments: JSONObject): String {
        val expected = PhoneBatchTools.parseSnapshotVersion(arguments)
        if (arguments.has("element")) {
            val dirWord = arguments.optString("direction").trim()
            if (dirWord.isNotEmpty()) return phone.act(arguments.number("element"), PhoneAct.Scroll(direction(dirWord), PhoneBatchTools.parseDistance(arguments)), expected)
            val percent = arguments.optInt("percent", -1)
            if (percent !in 0..100) throw AssistantToolException("Give percent (0..100) for a slider, or direction (up/down/left/right) to swipe an element")
            return phone.act(arguments.number("element"), PhoneAct.Progress(percent / 100f), expected)
        }
        if (!arguments.has("x1") || !arguments.has("y1") || !arguments.has("x2") || !arguments.has("y2")) {
            throw AssistantToolException("Give element with percent/direction, or x1, y1, x2, y2 of the picture")
        }
        val (x1, y1) = picturePoint(arguments.optInt("x1"), arguments.optInt("y1"))
        val (x2, y2) = picturePoint(arguments.optInt("x2"), arguments.optInt("y2"))
        val duration = arguments.optLong("duration_ms", PhoneGestures.SWIPE_MILLIS)
        val holdStart = if (arguments.flag("hold_start")) PhoneGestures.HOLD_MILLIS else 0L
        return phone.drag(x1, y1, x2, y2, durationMillis = duration, holdStartMillis = holdStart, expectedVersion = expected)
    }

    private suspend fun pinch(arguments: JSONObject): String {
        val (x, y) = picturePoint(arguments.optInt("x"), arguments.optInt("y"))
        val scale = arguments.optDouble("scale", 1.0).toFloat()
        if (scale <= 0f || scale == 1f) throw AssistantToolException("Give a scale > 1 to zoom in or < 1 to zoom out")
        return phone.pinch(x, y, scale, PhoneBatchTools.parseSnapshotVersion(arguments))
    }

    private fun picturePoint(x: Int, y: Int): Pair<Int, Int> {
        val shot = lastShot ?: throw AssistantToolException("Look at the screen first: x and y are the picture's")
        return shot.onScreen(x, y)
    }

    /** The last picture sent: invalidated whenever a non-picture screen read supersedes it. */
    @Volatile private var lastShot: PhoneShot? = null

    private suspend fun guarded(block: suspend () -> String): String = try {
        if (!phone.on) throw AssistantToolException(OFF)
        block()
    } catch (refused: PhoneException) {
        throw AssistantToolException(refused.message ?: "The phone refused")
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
        /** The tools that act: the last of them in a reply reads the screen after it. */
        val ACTS = setOf("phone_open_app", "phone_open", "phone_tap", "phone_type", "phone_fill", "phone_actions", "phone_scroll", "phone_drag", "phone_pinch", "phone_key")
        private val CHANGE_EXPECTING = setOf("phone_tap", "phone_scroll", "phone_drag", "phone_pinch", "phone_type", "phone_fill", "phone_actions", "phone_key")
        private const val SUMMARY = 60
        private const val OFF = "Phone control is off: the user turns it on in iCode's Settings › Assistant › Phone control"

        private fun text(name: String, description: String, required: Boolean = true) = AssistantParameter(name, description, AssistantParameterType.Text, required)
        private fun int(name: String, description: String, required: Boolean = true) = AssistantParameter(name, description, AssistantParameterType.Integer, required)
        private fun numberParam(name: String, description: String, required: Boolean = true) = AssistantParameter(name, description, AssistantParameterType.Number, required)
        private fun flag(name: String, description: String) = AssistantParameter(name, description, AssistantParameterType.Boolean, required = false)
    }
}
