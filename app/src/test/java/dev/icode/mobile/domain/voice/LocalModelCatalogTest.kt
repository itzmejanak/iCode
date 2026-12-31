package dev.icode.mobile.domain.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalModelCatalogTest {
    @Test
    fun `everything that is downloaded has a checksum`() {
        LocalModelCatalog.entries.forEach { spec ->
            assertTrue(spec.id, spec.sha256.length == 64 && spec.files.all { it.sha256.length == 64 })
            assertTrue(spec.id, spec.url.startsWith("https://") && spec.requiredFiles.isNotEmpty() && spec.sizeMb > 0)
        }
    }

    @Test
    fun `each language goes to the recognizer that knows it`() {
        fun heardBy(language: String?, phone: String = "en-US") = LocalVoiceInventory().hearingModel(null, language, phone)?.id
        assertEquals(LocalModelCatalog.ENGLISH_STT, heardBy("en-US"))
        assertEquals("stt-tiny-ja", heardBy("ja-JP"))
        assertEquals("stt-tiny-hi-mr-ur", heardBy("hi-IN"))
        assertEquals("stt-tiny-fr-de", heardBy("de-DE"))
        assertEquals("Android's own word for a language counts too", "stt-tiny-id-ms", heardBy("in-ID"))
        assertEquals("TinyASR has not got Filipino", LocalModelCatalog.QWEN3_ASR_STT, heardBy("fil-PH"))
        assertNull("One typed that none knows is not heard as English", heardBy("xx"))
        assertEquals("Left automatic it is the phone's", "stt-tiny-fr-de", heardBy(null, phone = "de-DE"))
        assertEquals("or English", LocalModelCatalog.ENGLISH_STT, heardBy("", phone = "xx"))
    }

    @Test
    fun `a recognizer someone has stays in use until they choose another`() {
        val large = LocalModelCatalog.PARAKEET_EN_STT
        val small = LocalModelCatalog.ENGLISH_STT
        fun heardBy(chosen: String?, vararg here: String) = LocalVoiceInventory(here.toSet()).hearingModel(chosen, "en-US", "en-US")?.id
        assertEquals("The one that is here", large, heardBy(null, large))
        assertEquals("While the chosen one is on its way too", large, heardBy(small, large))
        assertEquals("The chosen one, once it is here", small, heardBy(small, large, small))
        assertEquals("With neither, the chosen one is the one to download", large, heardBy(large))
        assertEquals(small, heardBy(null))
    }

    @Test
    fun `a language is in one pack only, and TinyASR is told it by its own name`() {
        val languages = TinyAsrModels.entries.flatMap { it.languages }
        assertEquals(languages.size, languages.toSet().size)
        assertEquals("en", TinyAsrModels.codeOf("en-US", listOf("en", "es")))
        assertEquals("zh-Hant", TinyAsrModels.codeOf("zh-TW", listOf("zh-Hans", "zh-Hant")))
        assertEquals("zh-Hans", TinyAsrModels.codeOf("zh-CN", listOf("zh-Hans", "zh-Hant")))
        assertEquals("uz-Cyrl", TinyAsrModels.codeOf("uz-Cyrl-UZ", listOf("uz-Latn", "uz-Cyrl")))
        assertEquals("nb", TinyAsrModels.codeOf("no-NO", listOf("nl", "nb")))
        assertEquals("he", TinyAsrModels.codeOf("iw-IL", listOf("he")))
        assertNull(TinyAsrModels.codeOf("de-DE", listOf("en")))
    }

    @Test
    fun `the voice is the one chosen, else one that is here, else the one to begin with`() {
        fun voice(chosen: String?, vararg here: String) = LocalVoiceInventory(here.toSet()).voiceModel(chosen).id
        assertEquals(LocalModelCatalog.DEFAULT_TTS, voice(null))
        assertEquals(LocalModelCatalog.KOKORO_EN_TTS, voice(null, LocalModelCatalog.KOKORO_EN_TTS))
        assertEquals(LocalModelCatalog.PIPER_TTS, voice(LocalModelCatalog.PIPER_TTS, LocalModelCatalog.KOKORO_EN_TTS))
        assertEquals("One no longer offered is no choice", LocalModelCatalog.DEFAULT_TTS, voice("tts-gone"))
    }

    @Test
    fun `a recognizer is ready only with Smart Turn, and says what is still to come`() {
        val english = LocalModelCatalog.byId(LocalModelCatalog.PARAKEET_EN_STT)!!
        val turn = LocalModelCatalog.byId(LocalModelCatalog.SMART_TURN_ID)!!
        assertEquals(english.sizeMb + turn.sizeMb, LocalVoiceInventory().missingMb(english))
        assertFalse(LocalVoiceInventory(setOf(english.id)).ready(english))
        assertEquals(turn.sizeMb, LocalVoiceInventory(setOf(english.id)).missingMb(english))
        assertTrue(LocalVoiceInventory(setOf(english.id, turn.id)).ready(english))
    }
}
