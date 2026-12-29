package dev.icode.mobile.domain.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DualStageBargeInTest {
    @Test
    fun `silence and echo change nothing`() {
        val bargeIn = DualStageBargeIn()
        repeat(20) {
            assertEquals(BargeInAction.None, bargeIn.observe(vadProb = 0.1f, micRms = 0.01f, playbackRms = 0.2f, aecActive = true))
        }
        // Without AEC, moderate playback echo below ratio threshold must be rejected.
        repeat(15) {
            assertEquals(BargeInAction.None, bargeIn.observe(vadProb = 0.90f, micRms = 0.18f, playbackRms = 0.20f, aecActive = false))
        }
    }

    @Test
    fun `brief cough ducks then restores volume without asking who spoke`() {
        val bargeIn = DualStageBargeIn(duckFrames = 3, listenFrames = 6, restoreQuietFrames = 3)
        assertEquals(BargeInAction.None, bargeIn.observe(0.85f, 0.10f, 0.15f, aecActive = true))
        assertEquals(BargeInAction.None, bargeIn.observe(0.85f, 0.10f, 0.15f, aecActive = true))
        assertEquals(BargeInAction.Duck, bargeIn.observe(0.85f, 0.10f, 0.15f, aecActive = true))

        assertEquals(BargeInAction.None, bargeIn.observe(0.10f, 0.01f, 0.03f, aecActive = true))
        assertEquals(BargeInAction.None, bargeIn.observe(0.10f, 0.01f, 0.03f, aecActive = true))
        assertEquals(BargeInAction.RestoreVolume, bargeIn.observe(0.10f, 0.01f, 0.03f, aecActive = true))
    }

    @Test
    fun `sustained speech ducks, then asks for the words, with and without AEC`() {
        val bargeIn = DualStageBargeIn(duckFrames = 2, listenFrames = 5, restoreQuietFrames = 3)
        assertEquals(BargeInAction.None, bargeIn.observe(0.80f, 0.12f, 0.15f, aecActive = true))
        assertEquals(BargeInAction.Duck, bargeIn.observe(0.80f, 0.12f, 0.15f, aecActive = true))
        assertEquals(BargeInAction.None, bargeIn.observe(0.80f, 0.12f, 0.15f, aecActive = true))
        assertEquals(BargeInAction.None, bargeIn.observe(0.80f, 0.12f, 0.15f, aecActive = true))
        assertEquals(BargeInAction.Listen, bargeIn.observe(0.80f, 0.12f, 0.15f, aecActive = true))

        // Loud human speech above no-AEC echo ratio also triggers Duck -> Listen.
        assertEquals(BargeInAction.None, bargeIn.observe(0.88f, 0.35f, 0.18f, aecActive = false))
        assertEquals(BargeInAction.Duck, bargeIn.observe(0.88f, 0.35f, 0.18f, aecActive = false))
        assertEquals(BargeInAction.None, bargeIn.observe(0.88f, 0.35f, 0.18f, aecActive = false))
        assertEquals(BargeInAction.None, bargeIn.observe(0.88f, 0.35f, 0.18f, aecActive = false))
        assertEquals(BargeInAction.Listen, bargeIn.observe(0.88f, 0.35f, 0.18f, aecActive = false))

        // Unclamped high playback RMS (0.54f) rejects 0.50f echo without AEC, accepts 0.85f human speech.
        repeat(10) {
            assertEquals(BargeInAction.None, bargeIn.observe(0.95f, 0.50f, 0.54f, aecActive = false))
        }
        assertEquals(BargeInAction.None, bargeIn.observe(0.95f, 0.85f, 0.54f, aecActive = false))
        assertEquals(BargeInAction.Duck, bargeIn.observe(0.95f, 0.85f, 0.54f, aecActive = false))
        assertEquals(BargeInAction.None, bargeIn.observe(0.95f, 0.85f, 0.54f, aecActive = false))
        assertEquals(BargeInAction.None, bargeIn.observe(0.95f, 0.85f, 0.54f, aecActive = false))
        assertEquals(BargeInAction.Listen, bargeIn.observe(0.95f, 0.85f, 0.54f, aecActive = false))
    }
}
