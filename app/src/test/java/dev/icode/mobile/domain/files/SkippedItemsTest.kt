package dev.icode.mobile.domain.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkippedItemsTest {
    @Test fun `what was placed is counted as what it is`() {
        assertEquals("app is there", FileWords.there(listOf("app"), "workspace"))
        assertEquals("3 workspaces are there", FileWords.there(listOf("a", "b", "c"), "workspace"))
        assertEquals("2 items are there", FileWords.there(listOf("a", "b")))
        assertTrue(FilesRules.isWorkspace("/workspace/app"))
        assertFalse(FilesRules.isWorkspace("/workspace/app/src"))
        assertFalse(FilesRules.isWorkspace("/storage/emulated/0/Download"))
    }

    @Test fun `caps listed items at 200 while keeping exact total and overflow count`() {
        val all = (1..250).map { "link-$it → /outside/$it" }
        val skipped = SkippedItems.of("They point outside of it", all)!!
        assertEquals(200, skipped.items.size)
        assertEquals(250, skipped.total)
        assertEquals(50, skipped.more)
        assertEquals("250 items stayed out", skipped.summary())
        assertTrue(skipped.asText().endsWith("…and 50 more"))
        assertEquals("They point outside of it", skipped.why())
        assertEquals("It points outside of it", SkippedItems.of("They point outside of it", all.take(1))!!.why())
    }

    @Test fun `empty skipped list yields null and merge combines totals up to 200 listed`() {
        assertNull(SkippedItems.of("none", emptyList()))
        val a = SkippedItems.of("Links stayed out", listOf("a → /x"), total = 1)!!
        val b = SkippedItems.of("Links stayed out", (1..210).map { "b$it" }, total = 210)!!
        val merged = SkippedItems.merge(listOf(a, b))!!
        assertEquals(211, merged.total)
        assertEquals(200, merged.items.size)
        assertEquals(11, merged.more)
        assertEquals("Links stayed out", merged.reason)
    }
}
