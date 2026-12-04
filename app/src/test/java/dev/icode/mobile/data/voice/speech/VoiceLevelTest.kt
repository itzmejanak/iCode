package dev.icode.mobile.data.voice.speech

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLevelTest {
    @Test
    fun `AndroidSpeech rmsToLevel maps quiet floor to 0, speech into mid range, and loud speech to 1`() {
        assertEquals(0f, AndroidSpeech.rmsToLevel(-2f), 0.001f)
        assertEquals(0f, AndroidSpeech.rmsToLevel(0f), 0.001f)
        assertEquals(0f, AndroidSpeech.rmsToLevel(Float.NaN), 0.001f)
        val medium = AndroidSpeech.rmsToLevel(5f)
        assertTrue("expected mid-range level for 5 dB, got $medium", medium in 0.45f..0.70f)
        assertEquals(1f, AndroidSpeech.rmsToLevel(10f), 0.001f)
        assertEquals(1f, AndroidSpeech.rmsToLevel(14f), 0.001f)
    }

    @Test
    fun `SpeechMicrophone pcmLevel rises monotonically from silence to loud PCM16 speech`() {
        assertEquals(0f, SpeechMicrophone.pcmLevel(ByteArray(0)), 0.001f)
        val quiet = SpeechMicrophone.pcmLevel(constantPcm(40))
        val soft = SpeechMicrophone.pcmLevel(constantPcm(500))
        val normal = SpeechMicrophone.pcmLevel(constantPcm(3_000))
        val loud = SpeechMicrophone.pcmLevel(constantPcm(14_000))
        assertEquals(0f, quiet, 0.01f)
        assertTrue("soft ($soft) should exceed quiet ($quiet)", soft > quiet)
        assertTrue("normal ($normal) should exceed soft ($soft)", normal > soft)
        assertTrue("loud ($loud) should reach near max", loud >= 0.95f)
    }

    private fun constantPcm(amplitude: Short): ByteArray {
        val buf = ByteBuffer.allocate(320).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 160) {
            buf.putShort(if (i % 2 == 0) amplitude else (-amplitude).toShort())
        }
        return buf.array()
    }
}
