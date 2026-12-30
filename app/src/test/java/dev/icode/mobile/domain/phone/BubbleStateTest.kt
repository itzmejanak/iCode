package dev.icode.mobile.domain.phone

import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantTerminal
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantTurn
import dev.icode.mobile.domain.answered
import dev.icode.mobile.domain.calling
import dev.icode.mobile.domain.phone.BubbleState.Acting
import dev.icode.mobile.domain.phone.BubbleState.Asking
import dev.icode.mobile.domain.phone.BubbleState.Done
import dev.icode.mobile.domain.phone.BubbleState.Error
import dev.icode.mobile.domain.phone.BubbleState.Hello
import dev.icode.mobile.domain.phone.BubbleState.Idle
import dev.icode.mobile.domain.phone.BubbleState.Listening
import dev.icode.mobile.domain.phone.BubbleState.Low
import dev.icode.mobile.domain.phone.BubbleState.Pressed
import dev.icode.mobile.domain.phone.BubbleState.Speaking
import dev.icode.mobile.domain.phone.BubbleState.Thinking
import dev.icode.mobile.domain.phone.BubbleState.Tucked
import dev.icode.mobile.domain.phone.BubbleState.Working
import dev.icode.mobile.domain.voice.Heard
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceState
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceState
import dev.icode.mobile.domain.writing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the pear shows, row by row of the design's table "What the bubble shows, and when". */
class BubbleStateTest {
    private val quiet = VoiceState()
    private val listening = VoiceState(heard = Heard(1, VoiceFrom.Bubble, "turn on", final = false))
    private val speaking = VoiceState(speaking = true)
    private val turn = AssistantTurn("/w/app", "app", "s1", "Thinking…")
    private val nothing = AssistantState()
    private val thinks = AssistantState(turn = turn)
    private val commands = AssistantState(turn = turn.calling(call(AssistantToolKind.Command)))
    private val acts = AssistantState(turn = turn.copy(onPhone = true))

    private fun call(kind: AssistantToolKind, id: String = "c1", words: String = "Run it") = AssistantCall(id, "tool", "{}", words, kind)

    private fun live(phase: LiveVoicePhase) = VoiceState(live = LiveVoiceState(phase = phase))

    @Test fun `each thing that goes on has its state`() {
        assertEquals(Idle, BubbleState.of(nothing, quiet))
        assertEquals(Thinking, BubbleState.of(thinks, quiet))
        assertEquals(Working, BubbleState.of(commands, quiet))
        assertEquals(Acting, BubbleState.of(acts, quiet))
        assertEquals(Speaking, BubbleState.of(nothing, speaking))
        assertEquals(Listening, BubbleState.of(nothing, listening))
    }

    @Test fun `a voice that has nothing to say yet hides nothing`() {
        val ready = VoiceState(ttsActive = true)
        assertEquals(Thinking, BubbleState.of(thinks, ready))
        assertEquals(Working, BubbleState.of(commands, ready))
        assertEquals("the turn is over: what is left is reading", Speaking, BubbleState.of(nothing, ready))
    }

    @Test fun `a command too quick to be seen shows for its moment`() {
        assertTrue(BubbleState.missed(commands = 1, seen = 0, wanted = Thinking))
        assertFalse("seen as it ran", BubbleState.missed(commands = 1, seen = 0, wanted = Working))
        assertFalse("nothing new", BubbleState.missed(commands = 1, seen = 1, wanted = Thinking))
        assertFalse("a new turn counts anew", BubbleState.missed(commands = 0, seen = 4, wanted = Thinking))
        assertFalse("what matters more is not held up", BubbleState.missed(commands = 1, seen = 0, wanted = Asking))
        val over = turn.calling(call(AssistantToolKind.Command)).answered("c1", "Thinking…").calling(call(AssistantToolKind.Read, "c2"))
        assertEquals("only commands count", 1, over.commands)
    }

    @Test fun `the calls themselves say when a command runs, whoever makes them`() {
        val both = turn.calling(call(AssistantToolKind.Read, "c2", "Read a.kt")).calling(call(AssistantToolKind.Command)).copy(terminal = AssistantTerminal("c1", "tab"))
        assertEquals("Run it", both.step)
        assertEquals(Working, BubbleState.of(AssistantState(turn = both), quiet))
        val reads = both.answered("c1", "Thinking…")
        assertEquals("one still reads", Thinking, BubbleState.of(AssistantState(turn = reads), quiet))
        assertEquals("the words are of what still runs", "Read a.kt", reads.step)
        assertEquals("its terminal is closed", null, reads.terminal)
        assertEquals(AssistantTurn("/w/app", "app", "s1", "Thinking…", commands = 1), reads.answered("c2", "Thinking…"))
    }

    @Test fun `once the model writes, it no longer waits`() {
        assertEquals("Thinking…", turn.copy(step = "Reconnecting…").writing("Thinking…").step)
        val runs = turn.calling(call(AssistantToolKind.Command))
        assertEquals("what runs beside it is still told", runs, runs.writing("Thinking…"))
        assertSame("nothing is drawn anew for each word", turn, turn.writing("Thinking…"))
    }

    @Test fun `where two go on, the first of the table shows`() {
        val order = listOf(listening to nothing, speaking to nothing, quiet to acts, quiet to commands, quiet to thinks)
        val shown = listOf(Listening, Speaking, Acting, Working, Thinking)
        order.forEachIndexed { first, (voice, _) ->
            order.drop(first).forEach { (_, assistant) -> if (voice != quiet) assertEquals(shown[first], BubbleState.of(assistant, voice)) }
        }
        assertEquals(Acting, BubbleState.of(AssistantState(turn = turn.copy(onPhone = true).calling(call(AssistantToolKind.Command))), quiet))
    }

    @Test fun `a live talk shows what it does, and one muted or cut off does not hide the work`() {
        assertEquals(Listening, BubbleState.of(acts, live(LiveVoicePhase.Listening)))
        assertEquals(Listening, BubbleState.of(nothing, live(LiveVoicePhase.Connecting)))
        assertEquals(Speaking, BubbleState.of(acts, live(LiveVoicePhase.Speaking)))
        assertEquals(Thinking, BubbleState.of(nothing, live(LiveVoicePhase.Thinking)))
        listOf(LiveVoicePhase.Muted, LiveVoicePhase.Error, LiveVoicePhase.Thinking).forEach { phase ->
            assertEquals("$phase", Acting, BubbleState.of(acts, live(phase)))
            assertEquals("$phase", Working, BubbleState.of(commands, live(phase)))
        }
        assertEquals(Idle, BubbleState.of(nothing, live(LiveVoicePhase.Muted)))
    }

    @Test fun `a finger, then a question, then what goes on, then what just happened, then rest`() {
        fun shown(going: BubbleState = Idle, asking: Boolean = false, finger: Boolean = false, moment: BubbleState? = null, resting: BubbleState? = null) =
            BubbleState.shown(going, asking, finger, moment, resting)
        assertEquals(Pressed, shown(Acting, asking = true, finger = true, moment = Error, resting = Tucked))
        assertEquals(Asking, shown(Speaking, asking = true, moment = Error, resting = Tucked))
        assertEquals(Acting, shown(Acting, moment = Done, resting = Tucked))
        listOf(Error, Done, Hello).forEach { assertEquals(it, shown(moment = it, resting = Low)) }
        assertEquals(Low, shown(resting = Low))
        assertEquals(Idle, shown())
    }

    @Test fun `a state stays long enough to be seen, and what cannot wait comes at once`() {
        assertEquals(500, BubbleState.wait(Thinking, shownFor = 100, next = Acting))
        assertEquals(0, BubbleState.wait(Thinking, shownFor = 600, next = Acting))
        assertEquals(0, BubbleState.wait(Thinking, shownFor = 90_000, next = Done))
        listOf(Asking, Error, Pressed, Idle, Hello).forEach { assertEquals("$it", 0, BubbleState.wait(Thinking, shownFor = 0, next = it)) }
        assertEquals("the finger is gone", 0, BubbleState.wait(Pressed, shownFor = 80, next = Acting))
    }

    @Test fun `a screen reader hears what goes on, and that a question waits`() {
        assertEquals("iCode assistant", BubbleState.words(Idle, asking = false, moment = null))
        assertEquals("Assistant acting on the phone, tap to look in, a question waits", BubbleState.words(Acting, asking = true, moment = null))
        assertEquals("Assistant running a command", BubbleState.words(Working, asking = false, moment = Error))
        assertEquals("Assistant finished", BubbleState.words(Idle, asking = false, moment = Done))
        assertEquals("Assistant stopped with an error, tap to see why", BubbleState.words(Idle, asking = false, moment = Error))
    }
}
