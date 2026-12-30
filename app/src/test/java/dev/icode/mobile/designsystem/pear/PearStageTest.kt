package dev.icode.mobile.designsystem.pear

import dev.icode.mobile.domain.phone.BubbleState
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pear on its way through the states, with a made-up clock. */
class PearStageTest {
    private val drawing = PearDrawing(JSONObject(File("src/main/assets/pear/pear.json").readText()))
    private val stage = PearStage(drawing)
    private val start = 50_000L

    @Test fun `every state and key the bubble has is drawn`() {
        assertEquals(BubbleState.entries.toSet(), drawing.poses.keys)
        assertEquals(5, drawing.keys.size)
    }

    @Test fun `the arms turn at once, the face changes behind the blink`() {
        stage.go(BubbleState.Asking, null, start)
        assertEquals("open", stage.face(start).pose.eyes)
        assertNull("not before the eyes are shut", stage.face(start + 89).pose.sign)
        assertEquals("ask", stage.face(start + 90).pose.sign)
        assertEquals(drawing.poses.getValue(BubbleState.Asking), stage.pose(start + 340))
        assertEquals(1f, stage.lids(start + 340))
    }

    @Test fun `at rest nothing is left to move, and it wakes again`() {
        stage.go(BubbleState.Idle, null, start)
        assertTrue(stage.moves(start + 9_000))
        stage.rest(true, start + 10_000)
        assertTrue("it fades out first", stage.moves(start + 10_100))
        assertEquals(0f, stage.strength(start + 10_340))
        assertFalse(stage.moves(start + 10_340))
        stage.rest(false, start + 60_000)
        assertEquals(0f, stage.strength(start + 60_000))
        assertEquals(1f, stage.strength(start + 60_340))
    }

    @Test fun `a covered pear still ends what it began, its sign's little pop too`() {
        stage.rest(true, start)
        stage.go(BubbleState.Asking, null, start)
        val pop = start + drawing.change.face + drawing.move("pop").lasts
        assertTrue(stage.moves(pop - 1))
        assertFalse(stage.moves(pop))
    }

    @Test fun `without animations it is there at once and still`() {
        stage.stand(BubbleState.Done, null, start)
        assertEquals(drawing.poses.getValue(BubbleState.Done), stage.pose(start))
        assertEquals("check", stage.face(start).pose.sign)
        assertEquals(1f, stage.lids(start))
        assertFalse(stage.moves(start))
        assertTrue("the sign is all there", start - stage.face(start).since >= drawing.move("pop").lasts)
    }

    @Test fun `let go it hops where it lands, whatever it does`() {
        stage.go(BubbleState.Thinking, null, start)
        stage.land(start + 300)
        assertEquals(PearShift.None, stage.landing.at(start + 100))
        assertTrue(stage.landing.at(start + 300 + 350).y < -7f)
        assertEquals(PearShift.None, stage.landing.at(start + 2_000))
        assertEquals("it breathes on", "breathe", stage.pose(start + 2_000).body)
    }

    @Test fun `no movement jumps from one state to the next`() {
        BubbleState.entries.forEach { from -> BubbleState.entries.forEach { to ->
            val stage = PearStage(drawing)
            stage.go(from, null, start)
            val at = start + 5_000L
            fun arm() = stage.pose(at).left?.let { it.turn + stage.left.at(at).turn }
            val before = arm()
            stage.go(to, null, at)
            val after = arm()
            if (before != null && after != null) assertEquals("$from to $to", before, after, 0.01f)
        } }
    }
}
