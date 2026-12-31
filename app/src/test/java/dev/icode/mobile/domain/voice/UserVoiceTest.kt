package dev.icode.mobile.domain.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A playing video goes quiet once the user speaks, and not for less. */
class UserVoiceTest {
    private val user = UserVoice()

    /** The frames at which it changed its mind. */
    private fun hears(vararg frames: Float) = frames.toList().mapIndexedNotNull { at, speech -> at.takeIf { user.hears(speech) } }

    @Test
    fun `about a tenth of a second of voice is the user, a click is not`() {
        assertEquals(emptyList<Int>(), hears(0.9f, 0.9f, 0.1f, 0.1f, 0.9f))
        assertFalse(user.speaks)
        hears(*FloatArray(5) { 0.9f })
        assertTrue(user.speaks)
    }

    @Test
    fun `a pause inside a sentence does not end it, silence does`() {
        hears(*FloatArray(5) { 0.9f })
        val longest = TurnEndRules.LONG_SILENCE_MS / 32
        assertEquals("the turn may still wait", emptyList<Int>(), hears(*FloatArray(longest) { 0.1f }))
        assertEquals(1, hears(*FloatArray(60) { 0.1f }).size)
        assertFalse(user.speaks)
    }
}
