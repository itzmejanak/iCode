package dev.icode.mobile.data.voice.live

import dev.icode.mobile.domain.voice.LiveVoicePhase
import org.junit.Assert.assertEquals
import org.junit.Test

/** A video plays on during a live conversation, as loud as it did, and is quiet only while the user or the assistant talks. */
class OtherSoundTest {
    private val told = mutableListOf<Boolean>()
    private var now = 0L
    private val others = OtherSound({ now }) { told += it }

    @Test
    fun `while nobody talks it plays as it did`() {
        others.plays(true)
        listOf(LiveVoicePhase.Awaiting, LiveVoicePhase.Thinking, LiveVoicePhase.Muted, LiveVoicePhase.Awaiting).forEach(others::phase)
        assertEquals(emptyList<Boolean>(), told)
    }

    @Test
    fun `it is quiet from the user's first sound until their words are sent, and while the assistant talks`() {
        others.phase(LiveVoicePhase.Listening)
        assertEquals("nothing else plays", emptyList<Boolean>(), told)
        others.plays(true)
        assertEquals(listOf(true), told)
        others.phase(LiveVoicePhase.Thinking)
        assertEquals("while it works the video is as loud as before", listOf(true, false), told)
        others.phase(LiveVoicePhase.Speaking)
        others.phase(LiveVoicePhase.Awaiting)
        assertEquals(listOf(true, false, true, false), told)
    }

    @Test
    fun `someone who speaks while it works is to be heard too, and a sound that came to nothing gives the video back`() {
        others.plays(true)
        others.phase(LiveVoicePhase.Thinking)
        others.voice(speaks = true)
        others.voice(speaks = false)
        assertEquals(listOf(true, false), told)
    }

    @Test
    fun `the next video, loud again by itself, is made quiet again`() {
        others.phase(LiveVoicePhase.Speaking)
        others.louder()
        assertEquals("nothing was lowered yet", emptyList<Boolean>(), told)
        others.plays(true)
        now += 60_000
        others.louder()
        assertEquals(listOf(true, true), told)
        // One that takes it back at once, each time: no tug of war, until the conversation moves on.
        now += 100
        others.louder()
        assertEquals(listOf(true, true), told)
        others.phase(LiveVoicePhase.Listening)
        assertEquals(listOf(true, true, true), told)
    }
}
