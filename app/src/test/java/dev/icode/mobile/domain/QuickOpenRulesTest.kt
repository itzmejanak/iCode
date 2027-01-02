package dev.icode.mobile.domain

import dev.icode.mobile.domain.files.BrowsedItem
import dev.icode.mobile.domain.files.StoragePlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickOpenRulesTest {
    private val root = "/data/data/dev.icode.mobile/files/workspaces/app"

    @Test fun `ranks exact and name matches before relative path matches`() {
        val files = listOf(
            file("src/other.kt"),
            file("src/readme-helper.kt"),
            file("readme/docs/guide.kt"),
            file("readme"),
        )
        val ranked = QuickOpenRules.rankFiles(files, "readme")
        assertEquals(listOf("readme", "src/readme-helper.kt", "readme/docs/guide.kt"), ranked.entries.map { it.path })
        assertFalse(ranked.truncated)
    }

    @Test fun `caps visible results and never matches workspace storage prefix`() {
        val files = (1..80).map { IndexedFile("file-$it.kt", "$root/src/file-$it.kt") }
        val ranked = QuickOpenRules.rankFiles(files, "file", root)
        assertEquals(QuickOpenRules.MAX_FILE_RESULTS, ranked.entries.size)
        assertEquals(80, ranked.total)
        assertTrue(ranked.truncated)
        assertTrue(QuickOpenRules.rankFiles(files, "workspaces", root).entries.isEmpty())
    }

    @Test fun `recent workspace files filter to root deduplicate open docs and fall back to index`() {
        val recent = listOf(
            browsed("other.kt", "/other/other.kt"),
            browsed("a.kt", "$root/src/a.kt"),
        )
        val openDocs = listOf(
            openDoc("a.kt", "$root/src/a.kt"),
            openDoc("b.kt", "$root/src/b.kt"),
            openDoc("outside.kt", "/elsewhere/outside.kt"),
        )
        val index = listOf(IndexedFile("c.kt", "$root/c.kt"))
        assertEquals(
            listOf("$root/src/a.kt", "$root/src/b.kt"),
            QuickOpenRules.recentWorkspaceFiles(recent, openDocs, index, root).map { it.path },
        )
        assertEquals(
            listOf("$root/c.kt"),
            QuickOpenRules.recentWorkspaceFiles(emptyList(), emptyList(), index, root).map { it.path },
        )
        assertEquals(
            2,
            QuickOpenRules.recentWorkspaceFiles(emptyList(), emptyList(), (1..5).map { IndexedFile("f$it", "$root/f$it") }, root, limit = 2).size,
        )
    }

    @Test fun `relative folder trims deep paths and hides root files`() {
        assertEquals("", QuickOpenRules.relativeFolder("$root/README.md", root))
        assertEquals("src/utils", QuickOpenRules.relativeFolder("$root/src/utils/helpers.ts", root))
        assertEquals("…/player/playback", QuickOpenRules.relativeFolder("$root/app/src/player/playback/Queue.kt", root))
        assertEquals("", QuickOpenRules.relativeFolder("/other/src/a.kt", root))
    }

    private fun file(path: String) = IndexedFile(path.substringAfterLast('/'), path)
    private fun browsed(name: String, location: String) = BrowsedItem(name, location, location, StoragePlace.Private, folder = false, changedAt = 0L)
    private fun openDoc(name: String, location: String) = OpenDocument(name, location, "", TextEncoding.Utf8, LineEnding.Lf, dirty = false, readOnly = false)
}
