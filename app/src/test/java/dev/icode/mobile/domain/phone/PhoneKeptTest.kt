package dev.icode.mobile.domain.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneKeptTest {
    private val kept = PhoneKept()
    private var town: String? = null

    @Test
    fun `a field a later step emptied is named, not reported as typed`() {
        val report = mutableListOf("[3] Street: Typed", "[5] Town: Typed")
        kept.wrote(0, 3, "[3] Street") { null }
        kept.wrote(1, 5, "[5] Town") { town }
        assertNull(kept.beforeTap())
        assertEquals(emptyList<String>(), kept.atEnd(report))

        town = ""
        assertEquals("[5] Town lost its text again, it now holds “”, so nothing was tapped", kept.beforeTap())
        assertEquals(listOf("[5] Town"), kept.atEnd(report))
        assertEquals(listOf("[3] Street: Typed", "[5] Town: lost its text again, it now holds “”"), report)
    }

    @Test
    fun `what a button did to the fields is not taken for a loss`() {
        kept.wrote(0, 3, "[3] Street") { "" }
        kept.tapped()
        assertNull(kept.beforeTap())
        assertTrue(kept.atEnd(mutableListOf("[3] Street: Typed")).isEmpty())
    }
}
