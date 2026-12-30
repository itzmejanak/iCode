package dev.icode.mobile.ui.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the bubble stands, on a phone of 1080 by 2400 pixels at three to a dp: 192 pixels of pear. */
class BubbleSpotTest {
    private val gestures = BubbleGround(1080, 2400, left = 0, top = 100, right = 0, bottom = 60, buttons = 0, density = 3f)
    private val buttons = gestures.copy(bottom = 144, buttons = 144)
    private val turned = BubbleGround(2400, 1080, left = 100, top = 72, right = 0, bottom = 60, buttons = 0, density = 3f)
    private val size = 192

    private fun at(edge: BubbleEdge, along: Float, ground: BubbleGround = gestures, resting: Boolean = false) = BubbleSpot(edge, along).corner(ground, size, resting)

    @Test fun `it stands at its edge, clear of the bars`() {
        assertEquals(1080 - 192 to 1200 - 96, at(BubbleEdge.Right, 0.5f))
        assertEquals(0 to 1200 - 96, at(BubbleEdge.Left, 0.5f))
        assertEquals(540 - 96 to 2400 - 60 - 24 - 192, at(BubbleEdge.Bottom, 0.5f))
    }

    @Test fun `all of it stays on the screen at each end of an edge`() {
        for (ground in listOf(gestures, buttons, turned)) for (edge in BubbleEdge.entries) for (along in listOf(0f, 0.02f, 0.5f, 0.98f, 1f)) {
            val (left, top) = at(edge, along, ground)
            assertTrue("$edge $along: $left", left >= ground.left && left + size <= ground.width - ground.right)
            assertTrue("$edge $along: $top", top >= ground.top && top + size <= ground.height - ground.bottom)
        }
    }

    @Test fun `at rest it is half behind a side, and looks over the bottom with its eyes`() {
        assertEquals(1080 - 96, at(BubbleEdge.Right, 0.5f, resting = true).first)
        assertEquals(-96, at(BubbleEdge.Left, 0.5f, resting = true).first)
        assertEquals("three eighths of it are gone", 2400 - 120, at(BubbleEdge.Bottom, 0.5f, resting = true).second)
    }

    @Test fun `over Android's buttons, and beside a cutout, it only fades`() {
        assertFalse(BubbleSpot(BubbleEdge.Bottom, 0.5f).sinks(buttons))
        assertEquals(at(BubbleEdge.Bottom, 0.5f, buttons), at(BubbleEdge.Bottom, 0.5f, buttons, resting = true))
        assertFalse(BubbleSpot(BubbleEdge.Left, 0.5f).sinks(turned))
        assertTrue(BubbleSpot(BubbleEdge.Right, 0.5f).sinks(turned))
        assertTrue(BubbleSpot(BubbleEdge.Bottom, 0.5f).sinks(gestures))
    }

    @Test fun `it looks to the middle of the screen`() {
        assertTrue(BubbleSpot(BubbleEdge.Left, 0.9f).looksRight())
        assertFalse(BubbleSpot(BubbleEdge.Right, 0.1f).looksRight())
        assertTrue(BubbleSpot(BubbleEdge.Bottom, 0.2f).looksRight())
        assertFalse(BubbleSpot(BubbleEdge.Bottom, 0.8f).looksRight())
    }

    @Test fun `let go it takes the nearest edge, and stays where it was along it`() {
        assertEquals(BubbleSpot(BubbleEdge.Right, 0.29f), BubbleSpot.nearest(800, 600, size, gestures))
        assertEquals(BubbleEdge.Left, BubbleSpot.nearest(100, 600, size, gestures).edge)
        assertEquals(BubbleSpot(BubbleEdge.Bottom, 0.5f), BubbleSpot.nearest(444, 2100, size, gestures))
        // The phone turned: the same edge, as far along it.
        assertEquals(2400 - 192, BubbleSpot(BubbleEdge.Right, 0.29f).corner(turned, size, false).first)
    }

    @Test fun `its words stand beside it, or over it, and never leave the screen`() {
        assertEquals(1080 - 192 - 12 - 400, BubbleSpot(BubbleEdge.Right, 0.5f).wordsLeft(gestures, size, 400))
        assertEquals(192 + 12, BubbleSpot(BubbleEdge.Left, 0.5f).wordsLeft(gestures, size, 400))
        assertEquals(540 - 200, BubbleSpot(BubbleEdge.Bottom, 0.5f).wordsLeft(gestures, size, 400))
        for (ground in listOf(gestures, turned)) for (edge in BubbleEdge.entries) for (along in listOf(0f, 1f)) for (words in listOf(60, 400, 840)) {
            val left = BubbleSpot(edge, along).wordsLeft(ground, size, words)
            assertTrue("$edge $along $words: $left", left >= 48 && left + words <= ground.width - 48)
        }
    }

    @Test fun `the strip its words stand in is level with it, or right over it`() {
        val beside = BubbleSpot(BubbleEdge.Right, 0.5f).wordsTop(gestures, size, strip = 384)
        assertEquals("level", 1200 - 192, beside)
        assertEquals("over it", 2400 - 60 - 24 - 192 - 12 - 384, BubbleSpot(BubbleEdge.Bottom, 0.5f).wordsTop(gestures, size, strip = 384))
    }
}
