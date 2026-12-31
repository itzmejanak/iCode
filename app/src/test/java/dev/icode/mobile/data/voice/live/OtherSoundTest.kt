package dev.icode.mobile.data.voice.live

import dev.icode.mobile.domain.voice.LiveVoicePhase
import org.junit.Assert.assertEquals
import org.junit.Test

/** A video plays on during a live conversation, and is quieter only while someone talks. */
class OtherSoundTest {
    private val told = mutableListOf<Boolean>()
    private val others = OtherSound { told += it }

    @Test
    fun `it is lowered from the user's first word to the last, and while the assistant answers`() {
        others.phase(LiveVoicePhase.Listening)
        others.plays(true)
        others.words("")
        assertEquals("listening alone lowers nothing", emptyList<Boolean>(), told)
        others.words("what is")
        others.words("what is this")
        assertEquals(listOf(true), told)
        others.phase(LiveVoicePhase.Thinking)
        assertEquals("while it works the video is as loud as before", listOf(true, false), told)
        others.phase(LiveVoicePhase.Speaking)
        others.words("")
        assertEquals(listOf(true, false, true), told)
        others.phase(LiveVoicePhase.Listening)
        assertEquals(listOf(true, false, true, false), told)
    }

    @Test
    fun `a video begun while the assistant talks is lowered at once, and the end gives all back`() {
        others.phase(LiveVoicePhase.Speaking)
        assertEquals("nothing else plays", emptyList<Boolean>(), told)
        others.plays(true)
        assertEquals(listOf(true), told)
        others.plays(false)
        assertEquals(listOf(true, false), told)
        others.phase(LiveVoicePhase.Listening)
        others.words("hello")
        assertEquals(listOf(true, false), told)
    }

    @Test
    fun `muted, nobody talks`() {
        others.plays(true)
        others.phase(LiveVoicePhase.Listening)
        others.words("turn it")
        others.phase(LiveVoicePhase.Muted)
        assertEquals(listOf(true, false), told)
    }
}
