package dev.icode.mobile.designsystem.pear

import androidx.compose.ui.graphics.toArgb
import dev.icode.mobile.domain.AccentColorRules
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sums that move the pear, on the file the app ships (docs/pear-assistant-plan.md, step 2). */
class PearPoseTest {
    private val pear = JSONObject(File("src/main/assets/pear/pear.json").readText())
    private val poses = pear.getJSONObject("states").let { all -> all.keys().asSequence().associateWith { PearPose.of(all.getJSONObject(it)) } }
    private val moves = pear.getJSONObject("moves").let { all -> all.keys().asSequence().associateWith { PearMove.of(all.getJSONObject(it)) } }
    private val change = PearChange.of(pear.getJSONObject("change"))
    private val idle = poses.getValue("idle")
    private val listening = poses.getValue("listening")

    @Test fun `a pose is what the file says, and what it leaves out is at rest`() {
        assertEquals(PearArm("hand-l", x = 60f, y = 154f, turn = 158f, front = true, move = null), listening.left)
        assertEquals(-3f, listening.lean)
        assertEquals("up", listening.brows)
        assertEquals("sound", listening.sign)
        assertEquals(1f to 1f, listening.wide to listening.tall)
        assertNull(idle.sign)
        assertEquals("wave", poses.getValue("hello").left?.move)
        assertEquals("breathe-slow" to true, idle.body to idle.glance)
    }

    @Test fun `a change starts where the pear is, passes the middle and ends in the new pose`() {
        val start = idle.toward(listening, 0f)
        assertEquals(idle.left!!.turn, start.left!!.turn)
        assertEquals(idle.lean, start.lean)
        val middle = idle.toward(listening, 0.5f)
        assertEquals((24f + 158f) / 2, middle.left!!.turn)
        assertEquals((160f + 154f) / 2, middle.left!!.y)
        assertEquals(-1.5f, middle.lean)
        poses.values.forEach { from -> poses.values.forEach { to -> assertEquals(to, from.toward(to, 1f)) } }
    }

    @Test fun `what cannot be between two poses is the new one's from the start`() {
        val start = idle.toward(listening, 0f)
        assertEquals(listening.left!!.piece to true, start.left!!.piece to start.left!!.front)
        assertEquals(listening.sign, start.sign)
        assertEquals(listening.eyes, start.eyes)
    }

    @Test fun `to the laptop and back the arms are simply gone and there`() {
        val working = poses.getValue("working")
        assertNull(idle.toward(working, 0.5f).left)
        assertEquals(idle.left, working.toward(idle, 0.1f).left)
    }

    @Test fun `a change that is overtaken goes on from where the arm was`() {
        val overtaken = idle.toward(listening, 0.4f)
        assertEquals(overtaken.left!!.turn, overtaken.toward(poses.getValue("done"), 0f).left!!.turn)
    }

    @Test fun `a change swings a little past its end and settles`() {
        assertEquals(0f, change.share(0))
        assertTrue((1L until change.ms).any { change.share(it) > 1.01f })
        assertEquals(1f, change.share(change.ms.toLong()))
        assertEquals(1f, change.share(Long.MAX_VALUE))
    }

    @Test fun `the face changes while the eyes are shut, and they open again`() {
        assertEquals(1f, change.lids(0))
        assertEquals(change.shut, change.lids(change.face.toLong()))
        assertEquals(1f, change.lids(2L * change.face))
        assertEquals(1f, change.lids(Long.MAX_VALUE))
        assertTrue((0L..2L * change.face).all { change.lids(it) in change.shut..1f })
    }

    @Test fun `each movement passes its points at their times`() {
        fun at(name: String, ms: Long) = moves.getValue(name).at(ms)
        assertEquals(PearShift.None, at("breathe", 0))
        assertEquals(PearShift(wide = 1.012f, tall = 0.984f), at("breathe", 1800))
        assertEquals(PearShift.None, at("breathe", 3600))
        assertEquals("slower at rest", at("breathe", 1800), at("breathe-slow", 2400))
        assertEquals("the finger is on the screen", PearShift.None, at("jab", 252))
        assertEquals(PearShift(y = -6f), at("jab", 700))
        assertEquals(PearShift(turn = 3f), at("leaf", 2700))
        assertEquals(0f, at("ring", 0).alpha)
        assertEquals(1f, at("ring", 336).alpha)
        assertEquals("the pop grows a little too big first", true, (0L..420L).any { at("pop", it).wide > 1.01f })
    }

    @Test fun `one without an end goes round, and one with an end leaves the pose itself`() {
        moves.forEach { (name, move) ->
            if (move.endless) {
                assertEquals(name, move.at(100), move.at(100L + 1_000_000L * move.ms))
            } else {
                assertEquals(name, PearShift.None, move.at(move.lasts))
                assertEquals(name, PearShift.None, move.at(Long.MAX_VALUE))
            }
        }
        assertEquals(4 * 700L, moves.getValue("wave").lasts)
        assertEquals("still waving at the fourth time", PearShift(turn = -20f), moves.getValue("wave").at(3 * 700L + 350))
    }

    @Test fun `a movement fades to the pose, so that standing still is no jump`() {
        val out = PearShift(x = -4f, y = 2f, turn = 10f, wide = 1.2f, tall = 0.5f, alpha = 0.3f)
        assertEquals(out, out.faded(1f))
        assertEquals(PearShift.None, out.faded(0f))
        assertEquals(PearShift(x = -2f, y = 1f, turn = 5f, wide = 1.1f, tall = 0.75f, alpha = 0.65f), out.faded(0.5f))
    }

    @Test fun `every accent gives the shades the design gives`() {
        val drawn = JSONObject(File("src/test/resources/pear/accents.json").readText())
        assertTrue(AccentColorRules.presets.all { drawn.has(AccentColorRules.hex(it.argb).lowercase()) })
        drawn.keys().forEach { accent ->
            val wanted = drawn.getJSONObject(accent).let { all -> all.keys().asSequence().associateWith(all::getString) }
            assertEquals(accent, wanted, pearAccent(AccentColorRules.parseHex(accent)!!).mapValues { AccentColorRules.hex(it.value.toArgb()).lowercase() })
        }
    }
}
