package dev.icode.mobile.domain.voice

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies Whisper log-mel feature extraction against Pipecat/transformers reference fixture
 * (`turn_features.txt`) and empirically tuned endpointing rules adapted from
 * AlexanderDetkov/droid `TurnTest.kt` (GPL-3.0).
 */
class TurnEndRulesTest {
    private fun signal(n: Int): FloatArray {
        var s = 12345L
        return FloatArray(n) { i ->
            s = (s * 1103515245L + 12345L) % 2147483648L
            val noise = s / 2147483648.0 - 0.5
            val t = i / 16000.0
            (0.3 * sin(2 * PI * 220 * t) + 0.2 * sin(2 * PI * 1375 * t + 0.5) * (i.toDouble() / n) + 0.05 * noise).toFloat()
        }
    }

    @Test
    fun `WhisperMelFeatures matches transformers reference within tolerance`() {
        val lines = javaClass.classLoader!!.getResource("turn_features.txt")!!.readText().lines().filter { it.isNotBlank() }
        var features = FloatArray(0)
        var worst = 0f
        for (line in lines) {
            val parts = line.split(" ")
            if (parts[0] == "n") {
                features = WhisperMelFeatures.extract(signal(parts[1].toInt()))
                assertEquals(parts[5].toFloat(), features.average().toFloat(), 2e-3f)
            } else {
                val frame = parts[1].toInt()
                for (m in 0 until 80) worst = maxOf(worst, abs(features[m * 800 + frame] - parts[2 + m].toFloat()))
            }
        }
        assertTrue("worst difference $worst exceeds 2e-3f", worst < 2e-3f)
    }

    @Test
    fun `readsFinished detects sentence endings and continuation words`() {
        assertTrue(TurnEndRules.readsFinished("Set an alarm for seven."))
        assertTrue(TurnEndRules.readsFinished("What are you looking at?"))
        assertTrue(TurnEndRules.readsFinished("Text Mama I'll be late!"))
        assertFalse(TurnEndRules.readsFinished("Could you suggest a reading list for someone interested in"))
        assertFalse(TurnEndRules.readsFinished("Rinse your um mouth with."))
        assertFalse(TurnEndRules.readsFinished("I was hoping you could maybe..."))
        assertFalse(TurnEndRules.readsFinished("Book a table for two and."))
        assertFalse(TurnEndRules.readsFinished("Cancel operation"))
        assertFalse(TurnEndRules.readsFinished(""))
        assertTrue(TurnEndRules.readsFinished("Make new schedule for tomorrow meeting", stop = false))
        assertFalse(TurnEndRules.readsFinished("Remind me to", stop = false))
        assertFalse(TurnEndRules.readsFinished("Text Mama that um", stop = false))
    }

    @Test
    fun `trailsOff catches incomplete fragments without blocking short complete requests`() {
        assertTrue(TurnEndRules.trailsOff("Are we able to"))
        assertTrue(TurnEndRules.trailsOff("I mean add it also to the"))
        assertTrue(TurnEndRules.trailsOff("Hmm."))
        assertTrue(TurnEndRules.trailsOff("Turn off the ones that are um"))
        assertTrue(TurnEndRules.trailsOff("I called the DMV, here is what they said:"))
        assertTrue(TurnEndRules.trailsOff("I was hoping you could maybe..."))
        assertFalse(TurnEndRules.trailsOff("Thank you."))
        assertFalse(TurnEndRules.trailsOff("Turn the lights on."))
        assertFalse(TurnEndRules.trailsOff("Set an alarm for 8 AM"))
        assertFalse(TurnEndRules.trailsOff("Who is this for?"))
        assertFalse(TurnEndRules.trailsOff(""))
    }

    @Test
    fun `fillerOnly and isBackchannel classify non-turn utterances cleanly`() {
        assertTrue(TurnEndRules.fillerOnly("Hmm."))
        assertTrue(TurnEndRules.fillerOnly("Um, uh..."))
        assertFalse(TurnEndRules.fillerOnly("Mm-hmm."))
        assertFalse(TurnEndRules.fillerOnly("Uh-huh"))
        assertFalse(TurnEndRules.fillerOnly("Um, call Katie."))
        assertTrue(TurnEndRules.isBackchannel("Yeah."))
        assertTrue(TurnEndRules.isBackchannel("uh-huh"))
        assertTrue(TurnEndRules.isBackchannel("got it!"))
        assertFalse(TurnEndRules.isBackchannel("Wait stop"))
    }

    @Test
    fun `judgeSilenceMs selects 900 1200 and 2500 ms tiers accurately`() {
        assertEquals(900, TurnEndRules.judgeSilenceMs(0.75f, "Open Chrome."))
        assertEquals(900, TurnEndRules.judgeSilenceMs(0.97f, "Open Chrome"))
        assertEquals(2500, TurnEndRules.judgeSilenceMs(0.99f, "I want to"))
        assertEquals(2500, TurnEndRules.judgeSilenceMs(0.20f, "Checking"))
        assertEquals(1200, TurnEndRules.judgeSilenceMs(0.75f, "Checking"))
        assertEquals(1200, TurnEndRules.judgeSilenceMs(0.30f, "Open Chrome."))
        assertEquals(1200, TurnEndRules.judgeSilenceMs(0.80f, "こんにちは", english = false))
        assertEquals(2500, TurnEndRules.judgeSilenceMs(0.20f, "こんにちは", english = false))
        assertEquals(2500, TurnEndRules.judgeSilenceMs(null, "And the"))
        assertEquals(1200, TurnEndRules.judgeSilenceMs(null, "Done."))
    }
}
