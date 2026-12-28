package dev.icode.mobile.domain.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalModelCatalogTest {
    @Test
    fun `catalog exposes verified Droid STT lineup and TTS models`() {
        LocalModelCatalog.entries.forEach { spec ->
            when (spec.archive) {
                LocalModelArchive.SingleFile -> assertTrue("${spec.id} missing sha256", !spec.sha256.isNullOrBlank())
                LocalModelArchive.TarBz2 -> {
                    assertTrue("${spec.id} tarball missing sha256", !spec.sha256.isNullOrBlank())
                    assertTrue("${spec.id} companion missing sha256", spec.files.all { !it.sha256.isNullOrBlank() })
                }
            }
        }
        assertEquals(4, LocalModelCatalog.sttModels().size)
        assertTrue(LocalModelCatalog.sttModels().none { it.id.contains("zipformer") })
        assertEquals(3, LocalModelCatalog.ttsModels().size)
        assertEquals(listOf("default"), LocalModelCatalog.byId(LocalModelCatalog.PIPER_COMPACT_TTS)?.speakers)
        assertTrue(LocalModelCatalog.byId(LocalModelCatalog.DEFAULT_TTS)!!.speakers.size > 1)
        assertTrue(SpeechProviderKind.Local.models.isEmpty())
        assertTrue(SpeechProviderKind.Local.serves(SpeechWay.Speaking))
        assertEquals(LocalModelCatalog.PARAKEET_EN_STT, LocalModelCatalog.recommendedSttFor("en-US").id)
        assertEquals(LocalModelCatalog.SENSEVOICE_STT, LocalModelCatalog.recommendedSttFor("ja-JP").id)
        assertEquals(LocalModelCatalog.QWEN3_ASR_STT, LocalModelCatalog.recommendedSttFor("hi-IN").id)
        assertEquals(LocalModelCatalog.QWEN3_ASR_STT, LocalModelCatalog.recommendedSttFor("id-ID").id)
        assertEquals(LocalModelCatalog.PARAKEET_V3_STT, LocalModelCatalog.recommendedSttFor("de-DE").id)
        assertEquals(LocalModelCatalog.PARAKEET_EN_STT, LocalModelCatalog.recommendedSttFor("xx-XX").id)
        assertEquals(LocalModelCatalog.DEFAULT_TTS, LocalModelCatalog.recommendedTtsFor("en-US", totalRamGb = 6).id)
        assertEquals(LocalModelCatalog.PIPER_COMPACT_TTS, LocalModelCatalog.recommendedTtsFor("en-US", totalRamGb = 4).id)
        assertEquals(LocalModelCatalog.KOKORO_MULTI_TTS, LocalModelCatalog.recommendedTtsFor("es-ES", totalRamGb = 6).id)
        assertEquals("On this phone (offline)", SpeechRules.where(SpeechProvider("l1", SpeechProviderKind.Local, "Local")))
        assertNull(SpeechProvider("local", SpeechProviderKind.Local, "On-device").voiceModelUsed)
        assertEquals("tts-piper-en-ljspeech", SpeechProvider("local", SpeechProviderKind.Local, "On-device", voiceModel = "tts-piper-en-ljspeech").voiceModelUsed)
        assertEquals("gpt-realtime-2.1-mini", SpeechProvider("cloud", SpeechProviderKind.OpenAI, "OpenAI").voiceModelUsed)
    }
}
