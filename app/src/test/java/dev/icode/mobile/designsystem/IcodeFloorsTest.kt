package dev.icode.mobile.designsystem

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the floating stack stands clear of (docs/workspaces-and-files.md): the highest floor on screen, and any sheet open. */
class IcodeFloorsTest {
    private fun floor(top: Float) = Rect(0f, top, 1080f, top + 144f)

    @Test fun `the stack stands above the highest floor on screen, and nothing once they have gone`() {
        val floors = IcodeFloors()
        val fab = Any()
        val bar = Any()
        assertNull(floors.highest)
        floors.report(bar, floor(2200f))
        floors.report(fab, floor(2050f))
        assertEquals(2050f, floors.highest)
        floors.report(fab, floor(2100f))
        assertEquals(2100f, floors.highest)
        floors.leave(fab)
        assertEquals(2200f, floors.highest)
        floors.leave(bar)
        assertNull(floors.highest)
    }

    @Test fun `a bar that shows nothing is no floor`() {
        val floors = IcodeFloors()
        val bar = Any()
        floors.report(bar, Rect.Zero)
        assertNull(floors.highest)
        floors.report(bar, floor(2200f))
        floors.report(bar, Rect(0f, 2344f, 1080f, 2344f))
        assertNull(floors.highest)
    }

    @Test fun `a sheet is open until the last open sheet leaves`() {
        val floors = IcodeFloors()
        val sheet = Any()
        val page = Any()
        floors.sheet(sheet)
        floors.sheet(page)
        floors.leave(sheet)
        assertTrue(floors.sheetOpen)
        floors.leave(page)
        assertFalse(floors.sheetOpen)
    }

    @Test fun `the stack is shown while it is visible and no sheet is open`() {
        val floors = IcodeFloors()
        assertFalse(floors.hidesStack(visible = true))
        floors.report(Any(), floor(2000f))
        assertFalse(floors.hidesStack(visible = true))
    }

    @Test fun `the stack is hidden while it is not visible, the Notifications page`() {
        val floors = IcodeFloors()
        assertTrue(floors.hidesStack(visible = false))
    }

    @Test fun `the stack is hidden while a sheet is open and shown again once it closes`() {
        val floors = IcodeFloors()
        val sheet = Any()
        floors.sheet(sheet)
        assertTrue(floors.hidesStack(visible = true))
        floors.leave(sheet)
        assertFalse(floors.hidesStack(visible = true))
    }

    @Test fun `with sheets over sheets, the stack is shown again only when the last one closes`() {
        val floors = IcodeFloors()
        val itemSheet = Any()
        val confirm = Any()
        floors.sheet(itemSheet)
        floors.sheet(confirm)
        floors.leave(itemSheet)
        assertTrue(floors.hidesStack(visible = true))
        floors.leave(confirm)
        assertFalse(floors.hidesStack(visible = true))
    }

    @Test fun `a sheet closing on the Notifications page leaves the stack hidden`() {
        val floors = IcodeFloors()
        val sheet = Any()
        floors.sheet(sheet)
        floors.leave(sheet)
        assertTrue(floors.hidesStack(visible = false))
    }

    @Test fun `a sheet counts as open from its first composition, before it is applied`() {
        val floors = IcodeFloors()
        val mark = SheetMark(floors)
        assertTrue(floors.hidesStack(visible = true))
        mark.onRemembered()
        assertTrue(floors.hidesStack(visible = true))
        mark.onForgotten()
        assertFalse(floors.hidesStack(visible = true))
    }

    @Test fun `a sheet whose composition is abandoned leaves the stack shown`() {
        val floors = IcodeFloors()
        SheetMark(floors).onAbandoned()
        assertFalse(floors.hidesStack(visible = true))
    }

    @Test fun `the hub is told only while it is shown, and a rail is no floor`() {
        val floors = IcodeFloors()
        floors.hubAt = Rect(1000f, 900f, 1080f, 1044f)
        assertNull(floors.hub)
        floors.hubShown = true
        assertEquals(1000f, floors.hub?.left)
        val rail = Any()
        floors.reportRail(rail, Rect(0f, 100f, 144f, 2340f))
        assertNull(floors.highest)
        assertEquals(1, floors.rails.size)
        floors.leave(rail)
        assertTrue(floors.rails.isEmpty())
    }
}
