package dev.icode.mobile.domain.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceMetricsTest {
    @Test
    fun `percentiles are nearest-rank, and none come of nothing`() {
        assertNull(Percentiles.of(emptyList()))
        assertEquals(Percentiles(count = 20, p50 = 10L, p90 = 18L, p95 = 19L), Percentiles.of((1L..20L).shuffled()))
    }

    @Test
    fun `a turn's times say what did not happen`() {
        assertEquals("first words 420 ms, first sound - ms", VoiceTurnTimes(firstWords = 420).toString())
    }
}
