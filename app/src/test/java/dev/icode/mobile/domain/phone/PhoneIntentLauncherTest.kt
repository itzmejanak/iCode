package dev.icode.mobile.domain.phone

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for typed launch rules, URI safety, ambiguity, extras, and chooser classification (#85). */
class PhoneIntentLauncherTest {
    private val clones = listOf(
        PackageEntry("com.example.notes.a", "Notes", "1.0", 1L, launcherActivity = "com.example.notes.a.Main"),
        PackageEntry("com.example.notes.b", "Notes", "2.0", 2L, launcherActivity = "com.example.notes.b.Main"),
        PackageEntry("com.example.todo", "Todo", "3.0", 3L, launcherActivity = "com.example.todo.Main"),
    )

    @Test fun `duplicate labels return AMBIGUOUS with all canonical candidates instead of guessing`() {
        val matched = PhoneLaunchRules.matchLabelCandidates("notes", clones)
        assertEquals(2, matched.size)
        val err = PhoneLaunchRules.disambiguate("notes", matched)!!
        assertEquals(PhoneErrorCode.AMBIGUOUS, err.code)
        assertEquals(listOf("com.example.notes.a", "com.example.notes.b"), err.candidates.map { it.packageName })
        assertTrue(err.format().contains("[AMBIGUOUS]"))
        assertTrue(err.format().contains("probe_duplicates=true"))
    }

    @Test fun `single match and zero matches classify cleanly`() {
        val one = PhoneLaunchRules.matchLabelCandidates("Todo", clones)
        assertNull(PhoneLaunchRules.disambiguate("Todo", one))
        val none = PhoneLaunchRules.matchLabelCandidates("Missing", clones)
        assertEquals(PhoneErrorCode.NOT_FOUND, PhoneLaunchRules.disambiguate("Missing", none)!!.code)
    }

    @Test fun `URI validation blocks raw file and unsafe schemes cleanly with UNSUPPORTED_TYPE`() {
        assertEquals(PhoneErrorCode.UNSUPPORTED_TYPE, PhoneLaunchRules.validateUri("file:///sdcard/a.pdf")!!.code)
        assertEquals(PhoneErrorCode.UNSUPPORTED_TYPE, PhoneLaunchRules.validateUri("javascript:alert(1)")!!.code)
        assertEquals(PhoneErrorCode.UNSUPPORTED_TYPE, PhoneLaunchRules.validateUri("not-a-uri")!!.code)
        assertNull(PhoneLaunchRules.validateUri("https://example.com/path"))
        assertNull(PhoneLaunchRules.validateUri("geo:27.7172,85.3240?q=Kathmandu"))
        assertNull(PhoneLaunchRules.validateUri("content://dev.icode.mobile.files/workspaces/a.txt"))
        assertNull(PhoneLaunchRules.validateUri("smsto:+15551234567"))
    }

    @Test fun `component parsing handles full, relative, and fallback package forms`() {
        assertEquals("com.example.app" to "com.example.app.MainActivity", PhoneLaunchRules.parseComponent("com.example.app/.MainActivity"))
        assertEquals("com.example.app" to "other.PkgActivity", PhoneLaunchRules.parseComponent("com.example.app/other.PkgActivity"))
        assertEquals("com.example.app" to "com.example.app.Sub", PhoneLaunchRules.parseComponent(".Sub", fallbackPackage = "com.example.app"))
        assertNull(PhoneLaunchRules.parseComponent(".Sub"))
    }

    @Test fun `action normalization maps friendly aliases and preserves explicit Android actions`() {
        assertEquals("android.intent.action.SEND", PhoneLaunchRules.normalizeAction("share"))
        assertEquals("android.intent.action.VIEW", PhoneLaunchRules.normalizeAction("VIEW"))
        assertEquals("android.intent.action.INSERT", PhoneLaunchRules.normalizeAction("insert"))
        assertEquals("com.custom.ACTION_DO", PhoneLaunchRules.normalizeAction("com.custom.ACTION_DO"))
    }

    @Test fun `typed extras parse primitives and typed wrappers and reject arrays`() {
        val extras = PhoneLaunchRules.parseExtras(
            JSONObject(
                """
                {
                  "android.intent.extra.TEXT": "hello",
                  "count": 3,
                  "flag": true,
                  "when": {"type": "long", "value": 1700000000000},
                  "ratio": {"type": "double", "value": 1.5}
                }
                """.trimIndent(),
            ),
        )
        assertEquals(LaunchExtraValue.Text("hello"), extras["android.intent.extra.TEXT"])
        assertEquals(LaunchExtraValue.IntValue(3), extras["count"])
        assertEquals(LaunchExtraValue.BoolValue(true), extras["flag"])
        assertEquals(LaunchExtraValue.LongValue(1700000000000L), extras["when"])
        assertEquals(LaunchExtraValue.DoubleValue(1.5), extras["ratio"])

        val bad = runCatching { PhoneLaunchRules.parseExtras(JSONObject("""{"list": [1, 2]}""")) }.exceptionOrNull()
        assertTrue(bad is PhoneControlException && bad.error.code == PhoneErrorCode.UNSUPPORTED_TYPE)
    }

    @Test fun `chooser detection triggers only when multiple handlers lack a concrete default`() {
        val two = listOf(
            ResolvedHandler("com.app.one", "Main", "One"),
            ResolvedHandler("com.app.two", "Main", "Two"),
        )
        assertTrue(PhoneLaunchRules.isChooserResolver("android", two))
        assertTrue(PhoneLaunchRules.isChooserResolver(null, two))
        assertFalse(PhoneLaunchRules.isChooserResolver("com.app.one", two))
        assertFalse(PhoneLaunchRules.isChooserResolver(null, two.take(1)))
    }
}
