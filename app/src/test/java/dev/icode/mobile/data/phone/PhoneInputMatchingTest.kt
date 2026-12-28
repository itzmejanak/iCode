package dev.icode.mobile.data.phone

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test fun `tightened matching rejects unrelated substring false positives and strategy cache resets`() {
        val longTarget = "prefix text that does not match 0123456789abcdefghij"
        assertFalse(PhoneInput.matchesDelivery(after = "WRONG 0123456789abcdefghij", before = "initial", text = longTarget, replace = true))
        assertFalse(PhoneInput.matchesDelivery(after = "abc XYZ extra", before = "abc", text = "XYZ", replace = false))
        assertFalse(PhoneInput.matchesDelivery(after = "abc WRONG XYZ", before = "abc", text = "XYZ", replace = false))
        assertTrue(PhoneInput.matchesDelivery(after = "hi hello world!", before = "hi ", text = "hello world", replace = false))
        assertTrue(PhoneInput.matchesDelivery(after = "123-456", before = "123", text = "456", replace = false))
        assertTrue(PhoneInput.matchesDelivery(after = "hello world.", before = "hello", text = "world", replace = false))
        assertTrue(PhoneInput.matchesDelivery(after = "line1\nline2", before = "old", text = "line1\r\nline2\n", replace = true))

        val cache = PhoneInputStrategyCache(maxEntries = 2)
        cache.put("a", inWeb = true, multiLine = false, PhoneInputStrategyCache.Strategy.Ime)
        cache.put("b", inWeb = false, multiLine = false, PhoneInputStrategyCache.Strategy.SetText)
        assertEquals(PhoneInputStrategyCache.Strategy.Ime, cache.get("a", inWeb = true, multiLine = false))
        cache.put("c", inWeb = false, multiLine = true, PhoneInputStrategyCache.Strategy.Shizuku)
        assertNull(cache.get("b", inWeb = false, multiLine = false))
        cache.reset()
        assertNull(cache.get("c", inWeb = false, multiLine = true))
    }

    @Test fun `deliver rechecks arrival after focus so async commits never double-type`() = runBlocking {
        val cache = PhoneInputStrategyCache()
        var committed = false
        var imeCalls = 0
        var setTextCalls = 0
        var shizukuCalls = 0
        var legacyCalls = 0
        val ok = cache.deliver(
            pkg = "com.example.chat",
            inWeb = true,
            multiLine = false,
            allowSetText = true,
            canUseIme = true,
            canUseShizuku = true,
            canUseLegacyPaste = true,
            focusOnFallback = true,
            arrived = { committed },
            focus = { committed = true },
            trySetText = { setTextCalls++; false },
            tryIme = { imeCalls++; true },
            tryShizuku = { shizukuCalls++; true },
            tryLegacyPaste = { legacyCalls++; true },
        )
        assertTrue(ok)
        assertEquals(1, setTextCalls)
        assertEquals(0, imeCalls)
        assertEquals(0, shizukuCalls)
        assertEquals(0, legacyCalls)
        assertEquals(PhoneInputStrategyCache.Strategy.SetText, cache.get("com.example.chat", inWeb = true, multiLine = false))
    }

    @Test fun `deliver caches IME strategy and skips shizuku when async IME commit arrives`() = runBlocking {
        val cache = PhoneInputStrategyCache()
        var committed = false
        var imeCalls = 0
        var shizukuCalls = 0
        val ok = cache.deliver(
            pkg = "com.example.web",
            inWeb = true,
            multiLine = true,
            allowSetText = false,
            canUseIme = true,
            canUseShizuku = true,
            canUseLegacyPaste = false,
            focusOnFallback = true,
            arrived = { committed },
            focus = {},
            trySetText = { error("setText should be disabled") },
            tryIme = { imeCalls++; committed = true; false },
            tryShizuku = { shizukuCalls++; true },
            tryLegacyPaste = { false },
        )
        assertTrue(ok)
        assertEquals(1, imeCalls)
        assertEquals(0, shizukuCalls)
        assertEquals(PhoneInputStrategyCache.Strategy.Ime, cache.get("com.example.web", inWeb = true, multiLine = true))
    }
}
