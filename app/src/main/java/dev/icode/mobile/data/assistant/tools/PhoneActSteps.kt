package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.data.phone.PhoneGestures
import dev.icode.mobile.domain.phone.PhoneAim
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhoneScrollDistance
import dev.icode.mobile.domain.phone.PhoneStep
import org.json.JSONObject

/** The steps of `phone_act`: what the model is told of them, and what it wrote, read back. What it wrote wrongly is said, never guessed. */
internal object PhoneActSteps {
    private val ACTS = listOf("tap", "type", "choose", "slide", "scroll", "key", "open", "wait", "copy", "paste")
    private val BY_PICTURE = listOf("drag", "pinch")

    /** [vision]: the model sees pictures, so it can name their points. */
    fun fields(vision: Boolean): List<AssistantParameter> = buildList {
        add(
            of(
                "act",
                "tap · type (text; without element or find: into the field that has the focus) · choose (option, in the list that element opens, or that is open) · slide (percent, a slider) · scroll (until its words show, or direction; the screen, or the list or picker given) · " +
                    "key · open (app, link or settings) · wait (until or seconds) · copy (keeps all the element says as name) · paste (types what copy kept as name)" + if (vision) " · drag, pinch (points of the picture)" else "",
                AssistantParameterType.Choice(ACTS + if (vision) BY_PICTURE else emptyList()),
                required = true,
            ),
        )
        add(of("element", "The control's number", AssistantParameterType.Integer))
        add(of("find", "Instead of element, for a control you have not seen yet because an earlier step brings it: what it says, exactly. It is waited for"))
        add(of("text", "type: the text"))
        add(of("replace", "type, paste: in place of what the field holds (default true); false: over what is selected, or else after it", AssistantParameterType.Boolean))
        add(of("submit", "type, paste: then the keyboard's own button, or Enter", AssistantParameterType.Boolean))
        add(of("hold", "tap: a long press", AssistantParameterType.Boolean))
        add(of("double_tap", "tap: twice", AssistantParameterType.Boolean))
        add(of("option", "choose: the option as the list says it; it is scrolled to"))
        add(of("percent", "slide: 0 to 100", AssistantParameterType.Integer))
        add(of("direction", "scroll (default down with until)", AssistantParameterType.Choice(PhoneDirection.entries.map { it.name.lowercase() })))
        add(of("distance", "scroll: small moves a picker by one or two, large goes far (default medium)", AssistantParameterType.Choice(PhoneScrollDistance.entries.map { it.word })))
        add(of("count", "scroll: 1 to 5 times", AssistantParameterType.Integer))
        add(of("capture_along", "scroll: also list what goes by (default with count or large)", AssistantParameterType.Boolean))
        add(of("key", PhoneKey.entries.joinToString { it.word }))
        addAll(PhoneOpening.parameters.map { it.copy(description = "open: ${it.description.replaceFirstChar(Char::lowercase)}") })
        add(of("until", "wait: words that are to appear. scroll: goes on until they show, to the end and back, and stops there"))
        add(of("seconds", "wait: at most this long with until (1 to 10, default 5), else this long (1 to 5)", AssistantParameterType.Integer))
        add(of("name", "copy, paste: the name the text is kept by, for this whole task and in every app"))
        if (vision) {
            add(of("x", "tap, drag, pinch: a point of the last picture, instead of element", AssistantParameterType.Integer))
            add(of("y", "The same", AssistantParameterType.Integer))
            add(of("x2", "drag: where to", AssistantParameterType.Integer))
            add(of("y2", "The same", AssistantParameterType.Integer))
            add(of("duration_ms", "drag: how long it takes (default ${PhoneGestures.SWIPE_MILLIS})", AssistantParameterType.Integer))
            add(of("hold_start", "drag: a long press first", AssistantParameterType.Boolean))
            add(of("scale", "pinch: over 1 zooms in, under 1 out", AssistantParameterType.Number))
        }
    }

    /** The tool that did this [step] before, by whose name its words and its app are known ([PhoneSummaries]). */
    fun oldName(step: JSONObject): String = when (val act = step.optString("act").trim().lowercase()) {
        "slide" -> "phone_drag"
        else -> "phone_$act"
    }

    private fun of(name: String, description: String, type: AssistantParameterType = AssistantParameterType.Text, required: Boolean = false) = AssistantParameter(name, description, type, required)

    fun step(index: Int, given: JSONObject, vision: Boolean, point: (Int, Int) -> Pair<Int, Int>, phone: PhoneControl): PhoneStep = Reader(index, given, vision, point, phone).step()

    private class Reader(index: Int, private val given: JSONObject, private val vision: Boolean, private val point: (Int, Int) -> Pair<Int, Int>, private val phone: PhoneControl) {
        private val act = given.optString("act").trim().lowercase()
        private val where = "steps[$index]" + if (act.isEmpty()) "" else " ($act)"

        fun step(): PhoneStep = when (act) {
            "tap" -> if (byPoint()) at("x", "y").let { (x, y) -> PhoneStep.TapAt(x, y, given.flag("hold"), given.flag("double_tap")) } else PhoneStep.Tap(aim(), given.flag("hold"), given.flag("double_tap"))
            "type" -> {
                if (byPoint()) refuse("types into an element: tap the point in a step before, then type without one")
                val text = if (has("text")) given.optString("text") else refuse("needs text")
                aimOrNull()?.let { PhoneStep.Type(it, text, on("replace"), given.flag("submit")) } ?: PhoneStep.TypeHere(text, on("replace"), given.flag("submit"))
            }
            "choose" -> words("option").let { option -> aimOrNull()?.let { PhoneStep.Choose(it, option) } ?: PhoneStep.Pick(option) }
            "slide" -> PhoneStep.Slide(aim(), whole("percent", 0..100))
            "scroll" -> scroll()
            "key" -> words("key").let { word -> PhoneStep.Key(PhoneKey.entries.firstOrNull { it.word.equals(word.replace('_', ' '), ignoreCase = true) } ?: refuse("has no key “$word”: ${PhoneKey.entries.joinToString { it.word }}")) }
            "open" -> if (has("check")) refuse("only opens: check with phone_open") else PhoneStep.Open(PhoneOpening.request(given, phone))
            "wait" -> given.textOrNull("until")?.let { PhoneStep.Until(it.trim(), if (has("seconds")) whole("seconds", 1..10) else 5) } ?: PhoneStep.Wait(if (has("seconds")) whole("seconds", 1..5) else 1)
            "copy" -> PhoneStep.Copy(aim(), words("name"))
            "paste" -> PhoneStep.Paste(aim(), words("name"), on("replace"), given.flag("submit"))
            "drag" -> drag()
            "pinch" -> pinch()
            else -> refuse("act is one of ${(ACTS + if (vision) BY_PICTURE else emptyList()).joinToString()}")
        }

        private fun scroll(): PhoneStep {
            val until = given.textOrNull("until")?.trim()
            val word = if (until != null && !has("direction")) PhoneDirection.Down.name else words("direction")
            val direction = PhoneDirection.entries.firstOrNull { it.name.equals(word, ignoreCase = true) } ?: refuse("goes up, down, left or right")
            val distance = PhoneBatchTools.parseDistance(given)
            val count = PhoneBatchTools.parseCount(given)
            if (has("find")) refuse("takes the number of the list, or none for the screen")
            val list = if (has("element")) number() else null
            if (until != null) return PhoneStep.ScrollTo(until, direction, list)
            return PhoneStep.Scroll(direction, list, distance, count, capture = if (has("capture_along")) given.flag("capture_along") else count > 1 || distance == PhoneScrollDistance.Large)
        }

        private fun drag(): PhoneStep {
            val (x1, y1) = at("x", "y")
            val (x2, y2) = at("x2", "y2")
            val millis = if (has("duration_ms")) given.optLong("duration_ms", PhoneGestures.SWIPE_MILLIS) else PhoneGestures.SWIPE_MILLIS
            return PhoneStep.Drag(x1, y1, x2, y2, millis, if (given.flag("hold_start")) PhoneGestures.HOLD_MILLIS else 0L)
        }

        private fun pinch(): PhoneStep {
            val (x, y) = at("x", "y")
            val scale = given.optDouble("scale", 1.0).toFloat()
            if (!(scale > 0f) || scale == 1f) refuse("needs a scale over 1 to zoom in, or under 1 to zoom out")
            return PhoneStep.Pinch(x, y, scale)
        }

        private fun aim(): PhoneAim = aimOrNull() ?: refuse("needs element, a control's number, or find, its words" + if (vision && act == "tap") ", or x and y of the picture" else "")

        private fun aimOrNull(): PhoneAim? {
            val words = given.textOrNull("find")?.trim()
            if (!has("element")) return words?.let(PhoneAim::Words)
            if (words != null) refuse("has both element and find: give the one that is meant")
            return PhoneAim.Number(number())
        }

        private fun number(): Int = given.optInt("element", -1).takeIf { it > 0 } ?: refuse("element is a control's number")

        private fun byPoint(): Boolean {
            if (!has("x") && !has("y")) return false
            if (has("element") || has("find")) refuse("has both a control and a point: give the one that is meant")
            return true
        }

        private fun at(x: String, y: String): Pair<Int, Int> {
            if (!vision) refuse("needs a picture, and this model does not see any")
            if (!has(x) || !has(y)) refuse("needs $x and $y of the picture")
            return point(given.optInt(x), given.optInt(y))
        }

        private fun words(name: String): String = given.textOrNull(name)?.trim() ?: refuse("needs $name")

        private fun whole(name: String, within: IntRange): Int = given.optInt(name, Int.MIN_VALUE).takeIf { it in within } ?: refuse("$name is ${within.first} to ${within.last}")

        private fun on(name: String): Boolean = !has(name) || given.optBoolean(name, true)

        private fun has(name: String): Boolean = given.has(name) && !given.isNull(name)

        private fun refuse(why: String): Nothing = throw AssistantToolException("$where $why")
    }
}
