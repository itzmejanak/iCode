package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.PhoneBatchCapacity
import dev.icode.mobile.domain.phone.PhoneBatchReport
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneFieldEntry
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhoneScrollDistance
import dev.icode.mobile.domain.phone.PhoneStep
import org.json.JSONObject

/**
 * Schemas and argument parsers for adaptive local phone batches (`phone_fill`, `phone_actions`)
 * and optional inline `finish` handling on phone action tools (docs/voice-and-phone-control.md).
 */
internal object PhoneBatchTools {
    val finishParam = AssistantParameter(
        name = "finish",
        description = "Optional: \"app\" or \"answer\" when this final action completes the user's request (avoids an extra phone_done turn)",
        type = AssistantParameterType.Choice(listOf("app", "answer")),
        required = false,
    )

    val snapshotVersionParam = AssistantParameter(
        name = "snapshot_version",
        description = "Optional snapshot_version from phone_screen/phone_foreground; rejects stale actions with SCREEN_CHANGED before touching the screen",
        type = AssistantParameterType.Integer,
        required = false,
    )

    fun parseSnapshotVersion(arguments: JSONObject): Long? =
        if (arguments.has("snapshot_version") && !arguments.isNull("snapshot_version")) {
            arguments.optLong("snapshot_version", -1L).takeIf { it > 0L }
        } else {
            null
        }

    val scrollParams: List<AssistantParameter> = listOf(
        AssistantParameter("direction", "up, down, left or right", AssistantParameterType.Text, required = true),
        AssistantParameter("element", "Element number to scroll/swipe (list, webpage, wheel picker, carousel; omit for screen)", AssistantParameterType.Integer, required = false),
        AssistantParameter("distance", "small (fine 1-2 tick picker nudge), medium (default), or large (fast jump)", AssistantParameterType.Choice(listOf("small", "medium", "large")), required = false),
        AssistantParameter("count", "Repeat 1..5 times locally in one call (default 1)", AssistantParameterType.Integer, required = false),
        AssistantParameter("capture_along", "Capture deduplicated read-only intermediate items passed during scroll (default true for count > 1 or distance=\"large\")", AssistantParameterType.Boolean, required = false),
        snapshotVersionParam,
        finishParam,
    )

    fun dragParams(includeVision: Boolean): List<AssistantParameter> = buildList {
        add(AssistantParameter("element", "Element number: with percent (0..100) for sliders, or direction for wheels/carousels", AssistantParameterType.Integer, required = false))
        add(AssistantParameter("percent", "Slider target 0..100 (with element)", AssistantParameterType.Integer, required = false))
        add(AssistantParameter("direction", "up, down, left or right (with element, for wheels/carousels)", AssistantParameterType.Text, required = false))
        add(AssistantParameter("distance", "small, medium (default), or large (with element + direction)", AssistantParameterType.Choice(listOf("small", "medium", "large")), required = false))
        if (includeVision) {
            add(AssistantParameter("x1", "Start x in picture pixels", AssistantParameterType.Integer, required = false))
            add(AssistantParameter("y1", "Start y in picture pixels", AssistantParameterType.Integer, required = false))
            add(AssistantParameter("x2", "End x in picture pixels", AssistantParameterType.Integer, required = false))
            add(AssistantParameter("y2", "End y in picture pixels", AssistantParameterType.Integer, required = false))
            add(AssistantParameter("duration_ms", "Drag duration in ms (default 350)", AssistantParameterType.Integer, required = false))
            add(AssistantParameter("hold_start", "Long-press at start before dragging", AssistantParameterType.Boolean, required = false))
        }
        add(snapshotVersionParam)
    }

    /** [arrived]: the phone reported the press, so pressing again would do it twice. */
    fun unchangedHint(seesPictures: Boolean, arrived: Boolean = false): String = if (arrived) {
        "\n(Note: the press arrived, but the screen did not visibly change. Do not press again at once: it may work unseen or take a while — use phone_wait to see.)"
    } else if (seesPictures) {
        "\n(Note: the screen did not visibly change after that action — inspect the picture, verify the target isn't covered/disabled, try phone_scroll with element if it is a wheel/picker, or tap by picture x, y.)"
    } else {
        "\n(Note: the screen did not visibly change after that action — if the target is a scroll wheel/picker, use phone_scroll with element and distance=\"small\"; otherwise verify it isn't disabled, scroll to reveal it, or try another control.)"
    }

    fun fillParams(capacity: PhoneBatchCapacity = PhoneBatchCapacity.Auto): List<AssistantParameter> = listOf(
        AssistantParameter(
            name = "fields",
            description = if (capacity.smartBatching) "Visible fields to fill in order (at most ${capacity.maxFields})" else "Step-by-step mode active: at most 1 field per call",
            type = AssistantParameterType.Items(
                AssistantParameterType.Fields(
                    listOf(
                        AssistantParameter("element", "Field element number", AssistantParameterType.Integer, required = true),
                        AssistantParameter("text", "Text to type", AssistantParameterType.Text, required = true),
                        AssistantParameter("replace", "Replace existing text (default true)", AssistantParameterType.Boolean, required = false),
                    ),
                ),
            ),
            required = true,
        ),
        AssistantParameter("tap_after", "Optional element number to tap after all fields succeed (e.g. checkbox or Submit)", AssistantParameterType.Integer, required = false),
        snapshotVersionParam,
        finishParam,
    )

    fun actionsParams(capacity: PhoneBatchCapacity = PhoneBatchCapacity.Auto): List<AssistantParameter> = listOf(
        AssistantParameter(
            name = "steps",
            description = if (capacity.smartBatching) {
                "Ordered sequence of predictable steps (at most ${capacity.maxSteps}). Automatically aborts and returns the live screen if any modal, dialog, error, or unexpected screen change appears."
            } else {
                "Step-by-step mode active (at most 1 step per call; re-reads screen after each action)."
            },
            type = AssistantParameterType.Items(
                AssistantParameterType.Fields(
                    listOf(
                        AssistantParameter("act", "Step kind: tap, type, scroll, key, or wait", AssistantParameterType.Choice(listOf("tap", "type", "scroll", "key", "wait")), required = true),
                        AssistantParameter("element", "Target element number (for tap, type, or container scroll)", AssistantParameterType.Integer, required = false),
                        AssistantParameter("text", "Text to type (for act=type)", AssistantParameterType.Text, required = false),
                        AssistantParameter("replace", "Replace existing text (default true)", AssistantParameterType.Boolean, required = false),
                        AssistantParameter("submit", "Press keyboard action / Enter after typing", AssistantParameterType.Boolean, required = false),
                        AssistantParameter("hold", "Long-press (for act=tap)", AssistantParameterType.Boolean, required = false),
                        AssistantParameter("double_tap", "Double-tap (for act=tap)", AssistantParameterType.Boolean, required = false),
                        AssistantParameter("direction", "up, down, left, or right (for act=scroll)", AssistantParameterType.Text, required = false),
                        AssistantParameter("distance", "small (fine picker nudge), medium (default), or large (fast jump)", AssistantParameterType.Choice(listOf("small", "medium", "large")), required = false),
                        AssistantParameter("count", "Repeat scroll 1..5 times (default 1)", AssistantParameterType.Integer, required = false),
                        AssistantParameter("key", "Key name (for act=key)", AssistantParameterType.Text, required = false),
                        AssistantParameter("seconds", "Seconds to wait 1..5 (for act=wait)", AssistantParameterType.Integer, required = false),
                    ),
                ),
            ),
            required = true,
        ),
        snapshotVersionParam,
        finishParam,
    )

    suspend fun runFill(phone: PhoneControl, arguments: JSONObject): String {
        val raw = arguments.optJSONArray("fields")
            ?: throw AssistantToolException("Give a \"fields\" array of {element, text} objects")
        if (raw.length() == 0) throw AssistantToolException("Give at least one field in \"fields\"")
        val entries = (0 until raw.length()).map { i ->
            val obj = raw.optJSONObject(i) ?: throw AssistantToolException("fields[$i] must be an object")
            val el = obj.optInt("element", -1).takeIf { it > 0 }
                ?: throw AssistantToolException("fields[$i].element must be a positive element number")
            if (!obj.has("text") || obj.isNull("text")) throw AssistantToolException("fields[$i] is missing \"text\"")
            val replace = !obj.has("replace") || obj.optBoolean("replace", true)
            PhoneFieldEntry(el, obj.optString("text"), replace)
        }
        val tapAfter = if (arguments.has("tap_after") && !arguments.isNull("tap_after")) {
            arguments.optInt("tap_after", -1).takeIf { it > 0 }
                ?: throw AssistantToolException("tap_after must be a positive element number")
        } else {
            null
        }
        return completed(phone.fill(entries, tapAfter, parseSnapshotVersion(arguments)))
    }

    suspend fun runActions(phone: PhoneControl, arguments: JSONObject): String {
        val raw = arguments.optJSONArray("steps")
            ?: throw AssistantToolException("Give a \"steps\" array of step objects")
        if (raw.length() == 0) throw AssistantToolException("Give at least one step in \"steps\"")
        val steps = (0 until raw.length()).map { i -> parseStep(i, raw.optJSONObject(i) ?: throw AssistantToolException("steps[$i] must be an object")) }
        return completed(phone.runSteps(steps, parseSnapshotVersion(arguments)))
    }

    /** A batch that stopped early did not do what it was asked: it is a refusal, and what it did do is in its words. */
    private fun completed(report: PhoneBatchReport): String =
        if (report.aborted) throw AssistantToolException(report.format()) else report.format()

    /** Applies optional inline `finish: "app" | "answer"` when present and valid. */
    fun applyFinish(phone: PhoneControl, arguments: JSONObject) {
        val word = arguments.optString("finish").trim()
        if (word.isEmpty()) return
        val what = PhoneFinish.entries.firstOrNull { it.name.equals(word, ignoreCase = true) }
            ?: throw AssistantToolException("finish is app or answer")
        phone.finish(what)
    }

    /** Parses optional `distance` (`small`/`medium`/`large`, default `Medium`). */
    fun parseDistance(arguments: JSONObject): PhoneScrollDistance {
        val word = arguments.optString("distance").trim()
        if (word.isEmpty()) return PhoneScrollDistance.Medium
        return PhoneScrollDistance.entries.firstOrNull { it.word.equals(word, ignoreCase = true) }
            ?: throw AssistantToolException("distance must be small, medium, or large")
    }

    /** Parses optional `count` (`1..5`, default `1`), rejecting out-of-range values cleanly. */
    fun parseCount(arguments: JSONObject): Int {
        if (!arguments.has("count") || arguments.isNull("count")) return 1
        val value = arguments.optInt("count", -1)
        if (value !in 1..5) throw AssistantToolException("count must be between 1 and 5")
        return value
    }

    private fun parseStep(index: Int, obj: JSONObject): PhoneStep {
        val act = obj.optString("act").trim().lowercase()
        return when (act) {
            "tap" -> PhoneStep.Tap(
                element = positiveInt(obj, "element", "steps[$index]"),
                hold = obj.optBoolean("hold", false),
                doubleTap = obj.optBoolean("double_tap", false),
            )
            "type" -> {
                if (!obj.has("text") || obj.isNull("text")) throw AssistantToolException("steps[$index] (type) is missing \"text\"")
                PhoneStep.Type(
                    element = positiveInt(obj, "element", "steps[$index]"),
                    text = obj.optString("text"),
                    replace = !obj.has("replace") || obj.optBoolean("replace", true),
                    submit = obj.optBoolean("submit", false),
                )
            }
            "scroll" -> {
                val word = obj.optString("direction").trim()
                val dir = PhoneDirection.entries.firstOrNull { it.name.equals(word, ignoreCase = true) }
                    ?: throw AssistantToolException("steps[$index] direction must be up, down, left, or right")
                val el = if (obj.has("element") && !obj.isNull("element")) positiveInt(obj, "element", "steps[$index]") else null
                PhoneStep.Scroll(dir, el, parseDistance(obj), parseCount(obj))
            }
            "key" -> {
                val word = obj.optString("key").trim().replace('_', ' ')
                val k = PhoneKey.entries.firstOrNull { it.word.equals(word, ignoreCase = true) }
                    ?: throw AssistantToolException("steps[$index] unknown key \"$word\"")
                PhoneStep.Key(k)
            }
            "wait" -> {
                val secs = if (obj.has("seconds") && !obj.isNull("seconds")) obj.optInt("seconds", -1) else 1
                if (secs !in 1..5) throw AssistantToolException("steps[$index].seconds must be between 1 and 5")
                PhoneStep.Wait(secs)
            }
            else -> throw AssistantToolException("steps[$index].act must be tap, type, scroll, key, or wait")
        }
    }

    private fun positiveInt(obj: JSONObject, name: String, prefix: String): Int =
        obj.optInt(name, -1).takeIf { it > 0 } ?: throw AssistantToolException("$prefix.$name must be a positive element number")
}
