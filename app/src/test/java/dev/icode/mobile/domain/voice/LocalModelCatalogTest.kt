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
        fun heardBy(language: String?, phone: String = "en-US") = LocalModelCatalog.sttFor(language, phone)?.id
        assertEquals(LocalModelCatalog.PARAKEET_EN_STT, heardBy("en-US"))
        assertEquals(LocalModelCatalog.SENSEVOICE_STT, heardBy("ja-JP"))
        assertEquals(LocalModelCatalog.QWEN3_ASR_STT, heardBy("hi-IN"))
        assertEquals(LocalModelCatalog.PARAKEET_V3_STT, heardBy("de-DE"))
        assertNull("One typed that none knows is not heard as English", heardBy("xx"))
        assertEquals("Left automatic it is the phone's", LocalModelCatalog.PARAKEET_V3_STT, heardBy(null, phone = "de-DE"))
        assertEquals("or English", LocalModelCatalog.PARAKEET_EN_STT, heardBy("", phone = "xx"))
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
