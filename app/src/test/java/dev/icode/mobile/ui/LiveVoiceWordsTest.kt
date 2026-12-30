package dev.icode.mobile.ui

import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.voice.LiveTranscript
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceState
import org.junit.Assert.assertEquals
import org.junit.Test

/** What live voice writes over its pear. */
class LiveVoiceWordsTest {
    private val listens = LiveVoiceState(LiveVoicePhase.Listening)
    private val nothing = LiveTranscript()

    @Test fun `it says that it heard nothing while the pear is confused, and no longer`() {
        assertEquals("I did not catch that", liveWhisperText(listens, nothing, PearState.Confused))
        assertEquals("", liveWhisperText(listens, nothing, PearState.Surprised))
        assertEquals("", liveWhisperText(listens, nothing))
    }

    @Test fun `words that come are shown, whatever was before them`() {
        assertEquals("turn it on", liveWhisperText(listens, LiveTranscript(user = "turn it on"), PearState.Confused))
        assertEquals("Speaking…", liveWhisperText(LiveVoiceState(LiveVoicePhase.Speaking), nothing, PearState.Confused))
        assertEquals("", liveWhisperText(LiveVoiceState(LiveVoicePhase.Muted), LiveTranscript(user = "turn it on")))
    }
}
