package dev.icode.mobile.domain.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What may become a workspace, its name, and what the page says at its foot (design/v2/entry/Import and Clone Redesign.html). */
class ComingsTest {
    private fun item(name: String, folder: Boolean = false) =
        BrowsedItem(name, "/phone/$name", "/storage/emulated/0/$name", StoragePlace.Shared, folder, bytes = 1, changedAt = 1)

    @Test fun `folders and packed files can come, an app and one compressed file cannot`() {
        assertTrue(Comings.fits("site", folder = true))
        assertTrue(Comings.fits("site.zip", folder = false))
        assertTrue(Comings.fits("site.tar.gz", folder = false))
        assertTrue("it stands there, and says why it cannot", Comings.fits("old.rar", folder = false))
        listOf("app.apk", "notes.txt.gz", "notes.txt").forEach { assertFalse(it, Comings.fits(it, folder = false)) }
        assertNull(Comings.refusal(listOf(item("site", folder = true), item("site.zip"))))
        assertEquals("iCode cannot open .rar", Comings.refusal(listOf(item("site.zip"), item("old.rar"))))
    }

    @Test fun `a name that is there, or cannot be one, gets a free one`() {
        assertEquals("site", Comings.nameOf("site.tar.gz", folder = false))
        assertEquals("site.tar", Comings.nameOf("site.tar", folder = true))
        assertEquals(listOf("notes-3", "config", "app"), Comings.proposed(listOf("notes", ".config", "app"), taken = setOf("notes", "notes-2")))
        assertEquals(listOf("site", "site-2"), Comings.proposed(listOf("site", "site"), taken = emptySet()))
        assertEquals(listOf("notes is there already", null), Comings.problems(listOf("notes", "new"), setOf("notes")))
        assertEquals("Two of them are called a", Comings.problems(listOf("a", "a"), emptySet()).first())
    }

    @Test fun `the foot says what its button does now`() {
        fun foot(chosen: List<BrowsedItem>?, top: Boolean = false) = ComingFoot.of("site", top, chosen)
        assertEquals(ComingFoot("Open the folder you want", "Copy In", can = false), foot(null, top = true))
        assertEquals(ComingFoot("site becomes a workspace", "Copy In", can = true), foot(null))
        assertEquals(ComingFoot("Each becomes a workspace", "Copy In 2", can = true), foot(listOf(item("a", true), item("b", true))))
        assertEquals(ComingFoot("It is unpacked", "Unpack In", can = true), foot(listOf(item("a.zip"))))
        assertEquals(ComingFoot("iCode cannot open .rar", "Copy In", can = false, refused = true), foot(listOf(item("a.rar"))))
        assertFalse(foot(emptyList()).can)
    }
}
