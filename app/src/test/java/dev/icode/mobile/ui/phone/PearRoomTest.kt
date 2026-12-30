package dev.icode.mobile.ui.phone

import androidx.compose.ui.geometry.Rect
import dev.icode.mobile.designsystem.IcodeFloors
import dev.icode.mobile.domain.phone.PhoneBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What iCode's page tells the pear of itself, from what its parts report (docs/voice-and-phone-control.md). */
class PearRoomTest {
    private val floors = IcodeFloors()

    private fun room(foot: Float = 2340f) = PearRoom.of(1080, 2400, foot, floors)

    @Test fun `a page with nothing on it leaves the pear the whole screen, and the keyboard is its floor`() {
        assertEquals(PearRoom(1080, 2400, foot = 2340), room())
        assertEquals(1500, room(foot = 1500f).foot)
    }

    @Test fun `a bar as wide as the page is its foot, a plus and the dock are things on it`() {
        floors.report("bar", Rect(0f, 2196f, 1080f, 2340f))
        floors.report("plus", Rect(888f, 1980f, 1056f, 2148f))
        floors.hubAt = Rect(1000f, 1100f, 1080f, 1300f)
        assertEquals(PearRoom(1080, 2400, foot = 2196, things = listOf(PhoneBounds(888, 1980, 1056, 2148))), room())
        floors.hubShown = true
        assertTrue(PhoneBounds(1000, 1100, 1080, 1300) in room().things)
    }

    @Test fun `a rail is where the page begins, on its own side`() {
        floors.reportRail("rail", Rect(0f, 100f, 144f, 2340f))
        assertEquals(144 to 1080, room().left to room().right)
        floors.leave("rail")
        floors.reportRail("rail", Rect(936f, 100f, 1080f, 2340f))
        assertEquals(0 to 936, room().left to room().right)
    }

    @Test fun `what is out of sight is not in the way, and an open sheet is told`() {
        floors.report("bar", Rect.Zero)
        floors.sheet("sheet")
        assertEquals(PearRoom(1080, 2400, foot = 2340, sheet = true), room())
    }
}
