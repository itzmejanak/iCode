package dev.icode.mobile.domain.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CursorMotionTest {
    @Test
    fun `approach trajectory curves smoothly between endpoints and clamps duration`() {
        val from = PhonePoint(100f, 900f)
        val to = PhonePoint(900f, 300f)
        val path = CursorMotion.trajectory(from, to, density = 3f)

        assertTrue(path.durationMillis in CursorMotion.MIN_GLIDE_MS..CursorMotion.MAX_GLIDE_MS)
        val start = path.pointAt(0f)
        val mid = path.pointAt(0.5f)
        val end = path.pointAt(1f)
        assertEquals(from.x, start.x, 0.01f)
        assertEquals(from.y, start.y, 0.01f)
        assertEquals(to.x, end.x, 0.01f)
        assertEquals(to.y, end.y, 0.01f)
        // Curved approach bends off the linear midpoint
        val linearMidX = (from.x + to.x) * 0.5f
        val linearMidY = (from.y + to.y) * 0.5f
        assertTrue(mid.x != linearMidX || mid.y != linearMidY)
    }

    @Test
    fun `linear swipe trajectory stays collinear and honors duration override`() {
        val from = PhonePoint(540f, 1500f)
        val to = PhonePoint(540f, 500f)
        val path = CursorMotion.trajectory(from, to, density = 3f, durationOverrideMillis = 300L, linear = true)

        assertEquals(300L, path.durationMillis)
        assertEquals(540f, path.pointAt(0.25f).x, 0.01f)
        assertEquals(540f, path.pointAt(0.5f).x, 0.01f)
        assertEquals(1000f, path.pointAt(0.5f).y, 0.01f)
    }

    @Test
    fun `tiny travel distance skips animation duration`() {
        val path = CursorMotion.trajectory(PhonePoint(200f, 200f), PhonePoint(200.5f, 200.5f), density = 3f)
        assertEquals(0L, path.durationMillis)
    }

    @Test
    fun `clamp bounds points to display pixels`() {
        assertEquals(PhonePoint(0f, 0f), CursorMotion.clamp(PhonePoint(-50f, -10f), 1080, 2400))
        assertEquals(PhonePoint(1079f, 2399f), CursorMotion.clamp(PhonePoint(2000f, 5000f), 1080, 2400))
        assertEquals(PhonePoint(10f, 20f), CursorMotion.clamp(PhonePoint(10f, 20f), 0, 0))
    }

    @Test
    fun `scroll stroke moves opposite to content scroll direction`() {
        val bounds = PhoneBounds(100, 200, 900, 1400)
        val (downStart, downEnd) = CursorMotion.scrollStroke(bounds, PhoneDirection.Down)
        assertTrue(downStart.y > downEnd.y)
        assertEquals(downStart.x, downEnd.x, 0.01f)

        val (upStart, upEnd) = CursorMotion.scrollStroke(bounds, PhoneDirection.Up)
        assertTrue(upStart.y < upEnd.y)

        val (rightStart, rightEnd) = CursorMotion.scrollStroke(bounds, PhoneDirection.Right)
        assertTrue(rightStart.x > rightEnd.x)

        val (leftStart, leftEnd) = CursorMotion.scrollStroke(bounds, PhoneDirection.Left)
        assertTrue(leftStart.x < leftEnd.x)
    }

    @Test
    fun `easing curves stay bounded and monotonic`() {
        assertEquals(0f, CursorMotion.easeOutCubic(-1f), 0.001f)
        assertEquals(1f, CursorMotion.easeOutCubic(2f), 0.001f)
        assertTrue(CursorMotion.easeOutCubic(0.5f) > 0.5f)
        assertEquals(0f, CursorMotion.easeInOutCubic(0f), 0.001f)
        assertEquals(0.5f, CursorMotion.easeInOutCubic(0.5f), 0.001f)
        assertEquals(1f, CursorMotion.easeInOutCubic(1f), 0.001f)
    }
}
