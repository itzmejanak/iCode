package dev.icode.mobile.domain.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
        assertEquals(SpeechField.Region, problem(provider(SpeechProviderKind.Azure)))
    }

    @Test
    fun `a second account of one service gets a name of its own`() {
        val one = provider(SpeechProviderKind.Deepgram).copy(id = "s-1")
        val new = provider(SpeechProviderKind.Deepgram)
        assertEquals("Deepgram", SpeechRules.freeName(new, listOf(SpeechProvider.Android)))
        assertEquals("Deepgram 2", SpeechRules.freeName(new, listOf(one)))
        assertEquals("Deepgram 3", SpeechRules.freeName(new, listOf(one, one.copy(id = "s-2", name = "deepgram 2 "))))
        assertEquals("Its own name is free to it", "Deepgram", SpeechRules.freeName(one, listOf(one)))
    }

    @Test
    fun `typed and emptied again, a provider is what it was`() {
        val saved = provider(SpeechProviderKind.OpenAI)
        assertEquals(saved, saved.copy(name = " OpenAI ", model = "", voice = "", speed = 1f, region = "").tidy())
    }

    @Test
    fun `a language is a tag, and none is the phone's`() {
        listOf(null, "", " ", "en", " en ", "en-GB", "zh-Hant-TW").forEach { assertNull(it, SpeechRules.languageProblem(it)) }
        listOf("English", "en_US", "English please").forEach { assertEquals(SpeechField.Language, SpeechRules.languageProblem(it)?.field) }
        assertEquals("de", VoiceState().languageUsed("de"))
        assertEquals("en-GB", VoiceState(language = "en-GB").languageUsed("de"))
    }

    @Test
    fun `why it could not listen fits on a bar, and a service's own words stay where only they say it`() {
        val service = SpeechProvider("s-1", SpeechProviderKind.Google, "Google Cloud", hasKey = true)
        fun reason(failure: SpeechFailure, detail: String? = null) =
            SpeechRules.reason(SpeechTrouble(failure, SpeechRules.words(failure, service, detail), SpeechWay.Listening), service)
        assertEquals("No answer from Google Cloud", reason(SpeechFailure.Server))
        assertEquals("Refused the key", reason(SpeechFailure.KeyRefused))
        assertEquals("Google Cloud failed: no such model", reason(SpeechFailure.Failed, "no such model"))
        (SpeechFailure.entries - SpeechFailure.Failed).forEach { assertTrue("$it: ${reason(it)}", reason(it).length <= 40) }
    }
}
