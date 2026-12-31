package dev.icode.mobile.domain.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Voices by name, not by their makers' codes. */
class VoiceNamesTest {
    @Test
    fun `a code is read as a name, and says who it is`() {
        assertEquals(VoiceName("af_bella", "Bella", "American, female"), VoiceNames.of(SpeechProviderKind.Local, "af_bella"))
        assertEquals(VoiceName("bm_george", "George", "British, male"), VoiceNames.of(SpeechProviderKind.Local, "bm_george"))
        assertEquals(VoiceName("aura-2-thalia-en", "Thalia", "Aura 2"), VoiceNames.of(SpeechProviderKind.Deepgram, "aura-2-thalia-en"))
        assertEquals("Alloy", VoiceNames.of(SpeechProviderKind.OpenAI, "alloy").name)
        assertEquals("One of the user's own stays as it is", "my-voice-7", VoiceNames.of(SpeechProviderKind.Azure, "my-voice-7").name)
    }

    @Test
    fun `the languages of a model fit a row, however many it knows`() {
        assertEquals("English", LocalModelCatalog.byId(LocalModelCatalog.PARAKEET_EN_STT)!!.known("en-US"))
        assertEquals("English, Chinese", LocalModelCatalog.byId(LocalModelCatalog.KOKORO_MULTI_TTS)!!.known("en-US"))
        LocalModelCatalog.sttModels().forEach { assertTrue(it.known("en-US"), it.known("en-US").length <= 24) }
        assertTrue(LocalModelCatalog.byId(LocalModelCatalog.ENGLISH_STT)!!.known("en-US").endsWith(" more"))
    }

    @Test
    fun `no voice iCode offers shows a code, and no two are called the same`() {
        LocalModelCatalog.ttsModels().filter { it.speakers.size > 1 }.forEach { model ->
            val names = model.speakers.map { VoiceNames.of(SpeechProviderKind.Local, it) }
            assertEquals(model.id, names.size, names.map { it.name to it.words }.distinct().size)
            assertTrue("${model.id}: ${names.map { it.name }}", names.none { '_' in it.name })
        }
    }
}
