package dev.icode.mobile.domain.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What a provider's page shows and refuses (docs/voice-and-phone-control.md). */
class SpeechRulesTest {
    private fun provider(kind: SpeechProviderKind) = SpeechProvider("", kind, kind.label)

    private fun problem(provider: SpeechProvider, key: Boolean = true) =
        SpeechRules.problem(provider, listOf(SpeechProvider.Android), keyGiven = key, keySaved = false)?.field

    @Test
    fun `where a provider sends things is said in words, on this phone too`() {
        assertEquals("Android's speech service", SpeechRules.where(SpeechProvider.Android))
        assertEquals("This phone", SpeechRules.where(SpeechProvider.Android, SpeechWay.Speaking))
        assertEquals("This phone, offline", SpeechRules.where(provider(SpeechProviderKind.Local)))
        val server = provider(SpeechProviderKind.OpenAICompatible)
        assertEquals("Your server", SpeechRules.where(server))
        assertEquals("speech.example.org", SpeechRules.where(server.copy(address = "https://speech.example.org/v1")))
    }

    @Test
    fun `a problem names the field it is about`() {
        assertNull(problem(provider(SpeechProviderKind.Local), key = false))
        assertNull(problem(provider(SpeechProviderKind.OpenAI)))
        assertEquals(SpeechField.Key, problem(provider(SpeechProviderKind.OpenAI), key = false))
        assertEquals(SpeechField.Name, problem(provider(SpeechProviderKind.OpenAI).copy(name = " ")))
        assertEquals(SpeechField.Address, problem(provider(SpeechProviderKind.OpenAICompatible)))
        assertEquals(SpeechField.Address, problem(provider(SpeechProviderKind.OpenAICompatible).copy(address = "http://example.org")))
        assertEquals(SpeechField.Language, problem(provider(SpeechProviderKind.OpenAI).copy(language = "English please")))
        assertEquals(SpeechField.Region, problem(provider(SpeechProviderKind.Azure)))
    }

    @Test
    fun `typed and emptied again, a provider is what it was`() {
        val saved = provider(SpeechProviderKind.OpenAI)
        assertEquals(saved, saved.copy(name = " OpenAI ", model = "", language = "  ", voice = "", speed = 1f, region = "").tidy())
        assertEquals("en", saved.copy(language = " en ").tidy().language)
    }
}
