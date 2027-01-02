package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorIntelligenceRulesTest {
    private val one = LanguagePlace("/ws/a.kt", "a.kt", TextRange(TextPosition(4, 2), TextPosition(4, 8)), "fun foo()")
    private val two = LanguagePlace("/ws/b.kt", "b.kt", TextRange(TextPosition(1, 0), TextPosition(1, 3)), "foo()")
    private val unnavigable = LanguagePlace("", "a.kt", TextRange(TextPosition(0, 0), TextPosition(0, 1)), "foo")

    @Test fun `decidePlaces handles empty single auto-open and lists`() {
        assertEquals(LanguagePlaceDecision.Failed("None"), EditorIntelligenceRules.decidePlaces(emptyList(), "None"))
        assertEquals(LanguagePlaceDecision.Jump(one), EditorIntelligenceRules.decidePlaces(listOf(one), "None", autoOpenSingle = true))
        assertEquals(LanguagePlaceDecision.ListPlaces(listOf(one)), EditorIntelligenceRules.decidePlaces(listOf(one), "None", autoOpenSingle = false))
        assertEquals(LanguagePlaceDecision.ListPlaces(listOf(unnavigable)), EditorIntelligenceRules.decidePlaces(listOf(unnavigable), "None"))
        assertEquals(LanguagePlaceDecision.ListPlaces(listOf(one, two)), EditorIntelligenceRules.decidePlaces(listOf(one, two), "None"))
    }

    @Test fun `wordAt extracts identifiers across offsets and punctuation`() {
        val text = "val readToken_1 = \$cache()"
        assertEquals("readToken_1", EditorIntelligenceRules.wordAt(text, 4))
        assertEquals("readToken_1", EditorIntelligenceRules.wordAt(text, 9))
        assertEquals("readToken_1", EditorIntelligenceRules.wordAt(text, 15))
        assertEquals("\$cache", EditorIntelligenceRules.wordAt(text, 20))
        assertEquals("", EditorIntelligenceRules.wordAt("   ()", 4))
    }

    @Test fun `parseGoToLine clamps past end and rejects invalid inputs`() {
        assertEquals(LineJumpTarget(12, clampedToEnd = false), EditorIntelligenceRules.parseGoToLine(":12", 40))
        assertEquals(LineJumpTarget(40, clampedToEnd = true), EditorIntelligenceRules.parseGoToLine(":99", 40))
        assertNull(EditorIntelligenceRules.parseGoToLine(":0", 40))
        assertNull(EditorIntelligenceRules.parseGoToLine(":-3", 40))
        assertNull(EditorIntelligenceRules.parseGoToLine(":abc", 40))
        assertNull(EditorIntelligenceRules.parseGoToLine(":", 40))
    }

    @Test fun `isValidRenameIdentifier and assistant prefills format cleanly`() {
        assertTrue(EditorIntelligenceRules.isValidRenameIdentifier("load_Token\$2"))
        assertFalse(EditorIntelligenceRules.isValidRenameIdentifier("2bad"))
        assertFalse(EditorIntelligenceRules.isValidRenameIdentifier("a-b"))
        assertFalse(EditorIntelligenceRules.isValidRenameIdentifier("   "))

        val problem = Diagnostic(Severity.Error, "src/main.ts", "Missing comma", "8:1", "ts")
        assertEquals(
            "Help fix this problem at src/main.ts:8: Missing comma (ts)\n\n\"a\": 1",
            EditorIntelligenceRules.assistantPromptForProblem("src/main.ts", 8, problem, "  \"a\": 1  "),
        )
        assertEquals(
            "Explain `readToken` at src/main.ts:10\n\nreadToken()",
            EditorIntelligenceRules.assistantPromptForWord("src/main.ts", 10, "readToken", "  readToken()"),
        )
    }
}
