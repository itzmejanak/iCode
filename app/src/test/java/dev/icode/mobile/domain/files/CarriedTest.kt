package dev.icode.mobile.domain.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What is carried, and where it may go (docs/workspaces-and-files.md). */
class CarriedTest {
    private val src = HeldItem("/w/app/src", "src", folder = true, workspace = false)
    private val readme = HeldItem("/w/app/README.md", "README.md", folder = false, workspace = false)
    private val app = HeldItem("/w/app", "app", folder = true, workspace = true)
    private val zip = HeldItem("/p/Download/site.zip", "site.zip", folder = false, workspace = false)

    private fun Carried.at(folder: String, top: Boolean = false) = refusal(folder, top) ?: there(folder, folder.substringAfterLast('/'), top)

    @Test fun `it says what it is, one by name and many by number`() {
        assertEquals("Copy src", Carried(CarryWork.Copy, listOf(src)).title)
        assertEquals("Move 2 items", Carried(CarryWork.Move, listOf(src, readme)).title)
        assertEquals("Pack app", Carried(CarryWork.Pack(CompressFormat.Zip, "app"), listOf(app)).title)
        assertEquals("Unpack site.zip", Carried(CarryWork.Unpack, listOf(zip)).title)
    }

    @Test fun `a copy goes anywhere but into itself, and beside itself it is a second one`() {
        val copy = Carried(CarryWork.Copy, listOf(src))
        assertEquals("To docs", copy.at("/w/app/docs"))
        assertEquals("A second one, right here", copy.at("/w/app"))
        assertEquals("Not into itself", copy.at("/w/app/src"))
        assertEquals("Not into itself", copy.at("/w/app/src/ui"))
        assertEquals("To src-old", copy.at("/w/app/src-old"))
    }

    @Test fun `what is moved does not go where it is`() {
        val move = Carried(CarryWork.Move, listOf(src, readme))
        assertEquals("It is here already", move.at("/w/app"))
        assertEquals("Not into itself", move.at("/w/app/src"))
        assertEquals("To docs", move.at("/w/app/docs"))
        // One of them from elsewhere: there is something to do.
        assertNull(move.copy(items = listOf(readme, zip)).refusal("/w/app", top = false))
    }

    @Test fun `among the workspaces only folders go, and become one`() {
        assertEquals("Becomes a workspace", Carried(CarryWork.Copy, listOf(src)).at("/w", top = true))
        assertEquals("Each becomes a workspace", Carried(CarryWork.Move, listOf(src, src.copy(location = "/w/app/lib", name = "lib"))).at("/w", top = true))
        assertEquals("Only folders go here", Carried(CarryWork.Copy, listOf(src, readme)).at("/w", top = true))
        assertEquals("Only folders go here", Carried(CarryWork.Pack(CompressFormat.Zip, "app"), listOf(app)).at("/w", top = true))
        assertEquals("Becomes a workspace", Carried(CarryWork.Unpack, listOf(zip)).at("/w", top = true))
        assertEquals("A second one, right here", Carried(CarryWork.Copy, listOf(app)).at("/w", top = true))
        assertEquals("It is here already", Carried(CarryWork.Move, listOf(app)).at("/w", top = true))
    }

    @Test fun `a packed file is made, or unpacked, right where it is`() {
        assertEquals("To app", Carried(CarryWork.Pack(CompressFormat.Zip, "src"), listOf(src)).at("/w/app"))
        assertEquals("To Download", Carried(CarryWork.Unpack, listOf(zip)).at("/p/Download"))
    }
}
