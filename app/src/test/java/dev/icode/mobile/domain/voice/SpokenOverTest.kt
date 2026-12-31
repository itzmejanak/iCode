package dev.icode.mobile.domain.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class SpokenOverTest {
    private fun means(said: String?, asked: Boolean = false) = SpokenOver.of(said, asked)

    @Test
    fun `a noise, a hum and an okay mean nothing`() =
        listOf(null, "", " ", "…", "Hmm.", "Um, uh...", "Mm-hmm.", "Okay.", "Yeah", "Got it!", "Um, okay").forEach {
            assertEquals("$it", SpokenOver.Nothing, means(it))
        }

    @Test
    fun `an okay answers a question`() {
        assertEquals(SpokenOver.Words, means("Yes.", asked = true))
        assertEquals("A noise still does not", SpokenOver.Nothing, means("Hmm", asked = true))
    }

    @Test
    fun `only stop and its like touch the work`() {
        listOf("Stop!", "stop it", "Please stop.", "Hey, cancel that", "Never mind").forEach { assertEquals(it, SpokenOver.Stop, means(it)) }
        listOf("Wait", "Be quiet, please", "Hold on", "Shush").forEach { assertEquals(it, SpokenOver.Quiet, means(it)) }
    }

    @Test
    fun `it is the same in Hindi`() {
        assertEquals(SpokenOver.Nothing, means("हाँ"))
        assertEquals(SpokenOver.Words, means("हाँ", asked = true))
        listOf("रुको", "bas").forEach { assertEquals(it, true, means(it) != SpokenOver.Words) }
    }

    @Test
    fun `a sentence is words, whatever it begins with`() =
        listOf("Stop the server on port 80", "Okay, now run the tests", "Wait for the build", "こんにちは").forEach {
            assertEquals(it, SpokenOver.Words, means(it))
        }
}
