package dev.icode.mobile.domain.voice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmRingBufferTest {
    @Test
    fun `ring buffer keeps chronological window across wrap-around and clears cleanly`() {
        val ring = PcmRingBuffer(capacitySamples = 5)
        assertEquals(0, ring.snapshot().size)

        ring.write(floatArrayOf(1f, 2f, 3f))
        assertArrayEquals(floatArrayOf(1f, 2f, 3f), ring.snapshot(), 0f)

        ring.write(floatArrayOf(4f, 5f, 6f, 7f))
        assertArrayEquals(floatArrayOf(3f, 4f, 5f, 6f, 7f), ring.snapshot(), 0f)

        ring.write(floatArrayOf(10f, 11f, 12f, 13f, 14f, 15f))
        assertArrayEquals(floatArrayOf(11f, 12f, 13f, 14f, 15f), ring.snapshot(), 0f)

        ring.clear()
        assertEquals(0, ring.snapshot().size)
    }

    @Test
    fun `pcm16 and float conversion round-trips accurately and inverse level matches rms`() {
        val source = floatArrayOf(-0.75f, -0.25f, 0f, 0.25f, 0.5f, 0.9f)
        val pcm = PcmRingBuffer.floatToPcm16(source)
        val decoded = PcmRingBuffer.pcm16ToFloat(pcm)
        assertArrayEquals(source, decoded, 1e-3f)

        val speechSamples = floatArrayOf(-0.15f, -0.05f, 0f, 0.05f, 0.10f, 0.12f)
        val rms = PcmRingBuffer.rms(speechSamples)
        val level = PcmRingBuffer.perceptualLevel(rms)
        assertTrue(level in 0.01f..0.99f)
        assertEquals(rms, PcmRingBuffer.linearRmsFromLevel(level), 1e-3f)
        assertEquals(0f, PcmRingBuffer.linearRmsFromLevel(0f), 0f)
    }
}
