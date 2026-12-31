package dev.icode.mobile.ui

import dev.icode.mobile.domain.Asked
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.phone.StepWords
import dev.icode.mobile.domain.voice.LiveTranscript
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What live voice writes over its pear: one thing at a time. */
class LiveVoiceWordsTest {
    private val nothing = LiveTranscript()
    private val words = LiveTranscript(user = "turn it on", assistant = "It is on")

    private fun says(phase: LiveVoicePhase, said: LiveTranscript = words, doing: String? = null, flash: PearState? = null, inChat: Boolean = false) =
        liveWords(LiveVoiceState(phase, error = "no microphone"), said, doing, flash, inChat)

    @Test fun `the user's words, then the step, then the answer`() {
        assertEquals(LiveWords("turn it on"), says(LiveVoicePhase.Listening))
        assertNull("what was sent does not stay", says(LiveVoicePhase.Thinking))
        assertEquals(LiveWords("Tapping “Search”", StepWords.Act.Touch), says(LiveVoicePhase.Thinking, doing = "Tap [3] “Search”"))
        assertEquals("muted, it says what it does all the same", LiveWords("Opening YouTube", StepWords.Act.Open), says(LiveVoicePhase.Muted, doing = "Open YouTube"))
        assertEquals(LiveWords("It is on"), says(LiveVoicePhase.Speaking, doing = "Tap “Search”"))
    }

    @Test fun `what the pear shows is not written`() =
        LiveVoicePhase.entries.minus(LiveVoicePhase.Error).forEach { assertNull(it.name, says(it, nothing)) }

    @Test fun `it says that it heard nothing while the pear is confused, and no longer`() {
        assertEquals(LiveWords("I did not catch that"), says(LiveVoicePhase.Listening, nothing, flash = PearState.Confused))
        assertEquals(LiveWords("I did not catch that"), says(LiveVoicePhase.Awaiting, nothing, flash = PearState.Confused))
        assertNull(says(LiveVoicePhase.Listening, nothing, flash = PearState.Surprised))
        assertEquals(LiveWords("turn it on"), says(LiveVoicePhase.Listening, flash = PearState.Confused))
    }

    @Test fun `in the chat nothing stands twice, and what is not there yet is still said`() {
        assertNull(says(LiveVoicePhase.Speaking, inChat = true))
        assertNull(says(LiveVoicePhase.Thinking, doing = "Open YouTube", inChat = true))
        assertEquals(LiveWords("turn it on"), says(LiveVoicePhase.Listening, inChat = true))
        assertEquals(LiveWords("no microphone"), says(LiveVoicePhase.Error, inChat = true))
    }

    @Test fun `a question says how it is answered, and then what it hears`() {
        val stop = Asked.Answer("Stop", Asked.Does.Send(ICodeIntent.StopAssistant))
        val yes = Asked("a", "Open YouTube?", yes = stop)
        assertEquals("Tap, or say “yes”", howToAnswer(yes, listens = true, heard = ""))
        assertEquals("yes please", howToAnswer(yes, listens = true, heard = "yes please"))
        assertEquals("muted, nobody hears a yes", "Tap to answer", howToAnswer(yes, listens = false, heard = ""))
        assertEquals("Tap to answer", howToAnswer(Asked("b", "Remove YouTube?", yes = stop, tapOnly = true), listens = true, heard = ""))
        assertEquals("Tap, or say it", howToAnswer(Asked("c", "Which one?", choices = listOf(stop)), listens = true, heard = ""))
        assertEquals("words in this chat are not for another one", "Tap to answer", howToAnswer(Asked("d", "Go on?", yes = stop, tapOnly = true, here = false), listens = true, heard = "hello"))
    }
}
