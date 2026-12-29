package dev.icode.mobile.domain.voice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmAudioTest {
    @Test
    fun `pcm16 and float round-trip and stay inside the 16-bit range`() {
        val source = floatArrayOf(-0.75f, -0.25f, 0f, 0.25f, 0.5f, 0.9f)
        assertArrayEquals(source, PcmAudio.toFloat(PcmAudio.toPcm16(source)), 1e-3f)
        assertArrayEquals(floatArrayOf(-1f, 1f), PcmAudio.toFloat(PcmAudio.toPcm16(floatArrayOf(-3f, 3f))), 1e-3f)
    }

    @Test
    fun `level is silent at zero and between the bounds for speech`() {
        assertEquals(0f, PcmAudio.level(0f), 0f)
        assertEquals(0f, PcmAudio.rms(FloatArray(0)), 0f)
        assertTrue(PcmAudio.level(PcmAudio.rms(floatArrayOf(-0.15f, -0.05f, 0f, 0.05f, 0.10f, 0.12f))) in 0.01f..0.99f)
    }
}
