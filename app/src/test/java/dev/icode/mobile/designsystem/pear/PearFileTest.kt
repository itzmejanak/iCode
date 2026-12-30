package dev.icode.mobile.designsystem.pear

import dev.icode.mobile.domain.phone.PhoneKey
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** The pear as the app reads it: written by `design/bubble/build.py`, never by hand (docs/pear-assistant-plan.md). */
class PearFileTest {
    private val file = File("src/main/assets/pear/pear.json")
    private val pear = JSONObject(file.readText())
    private val pieces = pear.getJSONObject("pieces")
    private val states = pear.getJSONObject("states").let { all -> all.keys().asSequence().associateWith(all::getJSONObject) }

    @Test fun `the states the pear can show are there, and no other`() {
        val shown = setOf(
            "idle", "hello", "listening", "thinking", "working", "acting", "speaking", "asking", "done", "error", "tucked", "low", "pressed",
            "connecting", "muted", "surprised", "confused", "sleepy", "sad", "celebrating", "excited", "happy",
        )
        assertEquals(shown, states.keys)
    }

    @Test fun `each Android key has its sign`() {
        val keys = PhoneKey.entries.filter { it.global }.map { it.name }.toSet()
        assertEquals(keys, pear.getJSONObject("keys").keys().asSequence().toSet())
    }

    @Test fun `every piece that is named is shipped, and every one shipped is named`() {
        val shipped = pieces.keys().asSequence().toSet()
        val named = setOf("feet", "torso", "sprout", "letter", "cheek-l", "cheek-r") + namedIn(pear)
        assertEquals("named, not shipped", emptySet<String>(), named - shipped)
        assertEquals("shipped, not named", emptySet<String>(), shipped - named)
        assertTrue("${file.length()} bytes", file.length() < 100_000)
    }

    @Test fun `a state's face, sign and laptop are drawn`() {
        states.forEach { (name, state) ->
            mapOf("eyes" to "eyes", "brows" to "brows", "mouth" to "mouths", "sign" to "signs").forEach { (part, drawn) ->
                val kind = state.optString(part)
                if (kind.isNotEmpty()) assertTrue("$name: $part $kind", pear.getJSONObject(drawn).has(kind))
            }
            assertTrue("$name has eyes", state.has("eyes"))
            if (state.optBoolean("tear")) assertEquals("$name: its tear falls", "tear", pear.getJSONArray("tear").getJSONObject(0).getString("move"))
            assertEquals("$name: two arms, or a laptop", !state.optBoolean("laptop"), state.optJSONArray("arms")?.length() == 2)
        }
    }

    @Test fun `every piece holds only what AndroidSVG draws, in the room it is given and in colours the pear has`() {
        val room = pear.getJSONArray("room").let { "${it.getInt(0)} ${it.getInt(0)} ${it.getInt(1)} ${it.getInt(1)}" }
        val colours = pear.getJSONObject("colours").keys().asSequence().toSet() + setOf("accent", "glow", "burn", "mark")
        val known = setOf("svg", "defs", "linearGradient", "radialGradient", "stop", "clipPath", "g", "path", "ellipse", "circle", "rect")
        pieces.keys().forEach { name ->
            val svg = pieces.getString(name)
            val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(svg.byteInputStream()).documentElement
            val all = root.getElementsByTagName("*").let { list -> List(list.length) { list.item(it) as Element } } + root
            assertEquals(name, room, root.getAttribute("viewBox"))
            assertEquals(name, emptySet<String>(), all.map { it.tagName }.toSet() - known)
            assertTrue("$name: no movement or style of its own", all.none { it.hasAttribute("class") || it.hasAttribute("style") })
            assertEquals(name, emptySet<String>(), Regex("@(\\w+)@").findAll(svg).map { it.groupValues[1] }.toSet() - colours)
            val ids = all.mapNotNull { it.getAttribute("id").ifEmpty { null } }.toSet()
            assertEquals("$name: its shades come with it, and no more", ids, Regex("url\\(#([^)]+)\\)").findAll(svg).map { it.groupValues[1] }.toSet())
        }
    }

    @Test fun `every movement that is named is there, runs from start to end, and one without an end does not jump`() {
        val moves = pear.getJSONObject("moves")
        val named = mutableSetOf("leaf", "blink", "glance")
        walk(pear) { key, value -> if (key == "move" || key == "body" || key == "talk") named += value as String }
        assertEquals(named, moves.keys().asSequence().toSet())
        moves.keys().forEach { name ->
            val move = moves.getJSONObject(name)
            assertTrue(name, move.getInt("ms") > 0 && move.getJSONArray("ease").length() == 4)
            val tracks = move.getJSONObject("tracks").let { all -> all.keys().asSequence().associateWith { all.getJSONArray(it).points() } }
            assertTrue(name, tracks.isNotEmpty())
            val unseen = tracks["alpha"]?.let { it.first().second == 0.0 && it.last().second == 0.0 } == true
            tracks.forEach { (track, points) ->
                assertTrue("$name $track", track in setOf("x", "y", "turn", "wide", "tall", "alpha"))
                assertEquals("$name $track", points.map { it.first }.sorted().distinct(), points.map { it.first })
                assertEquals("$name $track", 0.0 to 1.0, points.first().first to points.last().first)
                val round = if (track == "turn") 360.0 else Double.MAX_VALUE
                if (move.getInt("times") == 0 && !unseen) assertEquals("$name $track", points.first().second.mod(round), points.last().second.mod(round), 0.0)
            }
        }
    }

    private fun JSONArray.points() = List(length()) { getJSONArray(it).let { point -> point.getDouble(0) to point.getDouble(1) } }

    private fun namedIn(value: Any): Set<String> = buildSet {
        walk(value) { key, found -> if (key == "piece" || key == "look") add(found as String) }
    }

    private fun walk(value: Any, key: String = "", seen: (String, Any) -> Unit) {
        when (value) {
            is JSONObject -> value.keys().forEach { walk(value.get(it), it, seen) }
            is JSONArray -> repeat(value.length()) { walk(value.get(it), key, seen) }
            is String -> seen(key, value)
        }
    }
}
