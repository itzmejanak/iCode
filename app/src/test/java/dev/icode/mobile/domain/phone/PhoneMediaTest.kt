package dev.icode.mobile.domain.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for `phone_media` filtering, sorting, MIME matching, and content URI checks. */
class PhoneMediaTest {
    private val media = listOf(
        MediaItemEntry("content://media/1", "vacation.jpg", "image/jpeg", 2048L, 100L, "DCIM/Camera", 1080, 1920),
        MediaItemEntry("content://media/2", "report.pdf", "application/pdf", 9000L, 300L, "Download/"),
        MediaItemEntry("content://media/3", "alpha.png", "image/png", 512L, 200L, "Pictures/"),
    )

    @Test fun `filtering by mime wildcard, query, and sorting work accurately`() {
        val images = PhoneMediaRules.filterAndSort(media, MediaRequest(MediaActionKind.QueryMedia, mimeType = "image/*", sort = MediaSort.Size))
        assertEquals(listOf("vacation.jpg", "alpha.png"), images.map { it.displayName })

        val named = PhoneMediaRules.filterAndSort(media, MediaRequest(MediaActionKind.QueryDocuments, query = "report", sort = MediaSort.Name))
        assertEquals(listOf("report.pdf"), named.map { it.displayName })
    }

    @Test fun `isSafeContentUri accepts only content scheme`() {
        assertTrue(PhoneMediaRules.isSafeContentUri("content://media/external/images/media/1"))
        assertFalse(PhoneMediaRules.isSafeContentUri("file:///sdcard/a.jpg"))
        assertFalse(PhoneMediaRules.isSafeContentUri(""))
    }

    @Test fun `format includes permission scope and item metadata`() {
        val out = MediaQueryResult("Found 1 item", "partial_visual", media.take(1)).format()
        assertTrue(out.contains("permission_scope: partial_visual"))
        assertTrue(out.contains("1080x1920"))
        assertTrue(out.contains("content://media/1"))
    }
}
