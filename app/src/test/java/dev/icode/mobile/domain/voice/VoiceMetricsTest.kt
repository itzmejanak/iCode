package dev.icode.mobile.domain.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceMetricsTest {
    @Test
    fun `percentile computes nearest-rank P50 P90 and P95`() {
        assertNull(VoiceMetrics.percentile(emptyList()))
        val values = (1L..20L).toList().shuffled()
        val p = VoiceMetrics.percentile(values)!!
        assertEquals(20, p.count)
        assertEquals(10L, p.p50)
        assertEquals(18L, p.p90)
        assertEquals(19L, p.p95)
    }

    @Test
    fun `ring buffer enforces capacity and summarizes without losing newer samples`() {
        val metrics = VoiceMetrics(capacity = 3)
        metrics.record(VoiceTurnSample(turnId = 1, speechEndToFirstAudioMs = 100, rssMb = 120))
        metrics.record(VoiceTurnSample(turnId = 2, speechEndToFirstAudioMs = 200, rssMb = 150, interrupted = true))
        metrics.record(VoiceTurnSample(turnId = 3, speechEndToFirstAudioMs = 300, rssMb = 140))
        metrics.record(VoiceTurnSample(turnId = 4, speechEndToFirstAudioMs = 400, rssMb = 180))

        assertEquals(listOf(2L, 3L, 4L), metrics.samples().map { it.turnId })
        val summary = metrics.summary()
        assertEquals(3, summary.totalTurns)
        assertEquals(1, summary.interruptedTurns)
        assertEquals(300L, summary.speechEndToFirstAudio?.p50)
        assertEquals(400L, summary.speechEndToFirstAudio?.p95)
        assertEquals(180, summary.peakRssMb)

        metrics.reset()
        assertEquals(0, metrics.summary().totalTurns)
        assertNull(metrics.summary().speechEndToFirstAudio)
    }
}
