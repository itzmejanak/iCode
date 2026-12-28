package dev.icode.mobile.data.voice.local

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class SileroVadDetectorTest {
    @Test
    fun `ContextWindowVad prepends previous 64 samples before each 512-sample frame`() {
        val seen = mutableListOf<FloatArray>()
        val vad = ContextWindowVad(
            compute = { window ->
                seen += window.copyOf()
                window.last()
            },
            free = {},
            contextSamples = 64,
        )

        val frame1 = FloatArray(512) { it.toFloat() }
        val frame2 = FloatArray(512) { (1000 + it).toFloat() }

        assertEquals(511f, vad.speechProbability(frame1), 0f)
        assertEquals(1511f, vad.speechProbability(frame2), 0f)

        assertEquals(2, seen.size)
        assertEquals(576, seen[0].size)
        // First window starts with 64 zeros followed by frame1.
        assertArrayEquals(FloatArray(64) { 0f }, seen[0].copyOfRange(0, 64), 0f)
        assertArrayEquals(frame1, seen[0].copyOfRange(64, 576), 0f)
        // Second window starts with the last 64 samples of frame1 (448..511), followed by frame2.
        assertArrayEquals(frame1.copyOfRange(448, 512), seen[1].copyOfRange(0, 64), 0f)
        assertArrayEquals(frame2, seen[1].copyOfRange(64, 576), 0f)
        vad.close()
    }
}
