package dev.icode.mobile.domain.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalModelCatalogTest {
    @Test
    fun `catalog exposes verified VAD Smart Turn and dual-tier STT models`() {
        assertNotNull(LocalModelCatalog.byId(LocalModelCatalog.VAD_SILERO_ID)?.sha256)
        assertNotNull(LocalModelCatalog.byId(LocalModelCatalog.SMART_TURN_ID)?.sha256)
        val zipformer = LocalModelCatalog.byId(LocalModelCatalog.DEFAULT_COMPACT_STT)!!
        assertEquals(LocalModelArchive.FileBundle, zipformer.archive)
        assertEquals(4, zipformer.files.size)
        assertTrue(zipformer.files.all { !it.sha256.isNullOrBlank() })
        assertEquals(zipformer.requiredFiles, zipformer.files.map { it.relativePath })
        assertTrue(LocalModelCatalog.sttModels().size >= 5)
        assertEquals(LocalModelCatalog.DEFAULT_COMPACT_STT, LocalModelCatalog.recommendedSttFor("en-US", totalRamGb = 6).id)
        assertEquals(LocalModelCatalog.PARAKEET_EN_STT, LocalModelCatalog.recommendedSttFor("en-US", totalRamGb = 8).id)
        assertEquals(LocalModelCatalog.SENSEVOICE_STT, LocalModelCatalog.recommendedSttFor("ja-JP", totalRamGb = 6).id)
        assertEquals(LocalModelCatalog.QWEN3_ASR_STT, LocalModelCatalog.recommendedSttFor("hi-IN", totalRamGb = 8).id)
        assertEquals(LocalModelCatalog.PARAKEET_V3_STT, LocalModelCatalog.recommendedSttFor("de-DE", totalRamGb = 6).id)
        assertEquals("On this phone (offline)", SpeechRules.where(SpeechProvider("l1", SpeechProviderKind.Local, "Local")))
    }
}
