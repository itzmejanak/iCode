package dev.icode.mobile.data.phone

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneInputMatchingTest {
    @Test fun `replace delivery detects exact match, multiline arrival, and refuses unchanged pre-existing substring`() {
        assertTrue(PhoneInput.matchesDelivery(after = "hello world", before = "", text = "hello world", replace = true))
        assertTrue(PhoneInput.matchesDelivery(after = "line1\nline2\n", before = "", text = "line1\nline2", replace = true))
        assertTrue(PhoneInput.matchesDelivery(after = "hello", before = "hello", text = "hello", replace = true))
        // Before already contained "hello", but field never actually changed to "hello" -> must NOT report delivered.
        assertFalse(PhoneInput.matchesDelivery(after = "hello world", before = "hello world", text = "hello", replace = true))
        assertFalse(PhoneInput.matchesDelivery(after = "", before = "", text = "hello", replace = true))
    }

    @Test fun `append delivery requires text growth and prevents double-typing after async commit`() {
        assertTrue(PhoneInput.matchesDelivery(after = "abcXYZ", before = "abc", text = "XYZ", replace = false))
        assertFalse(PhoneInput.matchesDelivery(after = "abc", before = "abc", text = "XYZ", replace = false))
        assertFalse(PhoneInput.matchesDelivery(after = "abc", before = "abc", text = "abc", replace = false))
        assertTrue(PhoneInput.matchesDelivery(after = "abcabc", before = "abc", text = "abc", replace = false))
    }
}
