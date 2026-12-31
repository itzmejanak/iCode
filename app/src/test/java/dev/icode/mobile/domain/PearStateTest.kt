package dev.icode.mobile.domain

import dev.icode.mobile.domain.PearState.Acting
import dev.icode.mobile.domain.PearState.Asking
import dev.icode.mobile.domain.PearState.Celebrating
import dev.icode.mobile.domain.PearState.Confused
import dev.icode.mobile.domain.PearState.Connecting
import dev.icode.mobile.domain.PearState.Done
import dev.icode.mobile.domain.PearState.Error
import dev.icode.mobile.domain.PearState.Excited
import dev.icode.mobile.domain.PearState.Happy
import dev.icode.mobile.domain.PearState.Hello
import dev.icode.mobile.domain.PearState.Idle
import dev.icode.mobile.domain.PearState.Listening
import dev.icode.mobile.domain.PearState.Low
import dev.icode.mobile.domain.PearState.Muted
import dev.icode.mobile.domain.PearState.Pressed
import dev.icode.mobile.domain.PearState.Sad
import dev.icode.mobile.domain.PearState.Sleepy
import dev.icode.mobile.domain.PearState.Speaking
import dev.icode.mobile.domain.PearState.Surprised
import dev.icode.mobile.domain.PearState.Thinking
import dev.icode.mobile.domain.PearState.Tucked
import dev.icode.mobile.domain.PearState.Working
import dev.icode.mobile.domain.voice.Heard
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceState
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the pear shows, row by row of the design's table "What it shows, and when". */
class PearStateTest {
    private val quiet = VoiceState()
    private val listening = VoiceState(heard = Heard(1, VoiceFrom.Bubble, "turn on", final = false))
    private val speaking = VoiceState(speaking = true)
    private val turn = AssistantTurn("/w/app", "app", "s1", "Thinking…")
    private val nothing = AssistantState()
    private val thinks = AssistantState(turn = turn)
    private val commands = AssistantState(turn = turn.calling(call(AssistantToolKind.Command)))
    private val acts = AssistantState(turn = turn.copy(onPhone = true))
    private val waits = AssistantState(turn = turn.copy(step = "Rate limited — retrying in 5s (1/5)…", waiting = true))

    private fun call(kind: AssistantToolKind, id: String = "c1", words: String = "Run it") = AssistantCall(id, "tool", "{}", words, kind)

    private fun live(phase: LiveVoicePhase) = VoiceState(live = LiveVoiceState(phase = phase))

    @Test fun `each thing that goes on has its state`() {
        assertEquals(Idle, PearState.of(nothing, quiet))
        assertEquals(Thinking, PearState.of(thinks, quiet))
        assertEquals(Working, PearState.of(commands, quiet))
        assertEquals(Acting, PearState.of(acts, quiet))
        assertEquals(Speaking, PearState.of(nothing, speaking))
        assertEquals(Listening, PearState.of(nothing, listening))
        val chats = VoiceState(heard = Heard(1, VoiceFrom.Chat, "turn on", final = false))
        assertEquals("each hears by its own microphone", listOf(Idle, Listening), listOf(VoiceFrom.Bubble, VoiceFrom.Chat).map { PearState.of(nothing, chats, it) })
        assertEquals(Idle, PearState.of(nothing, listening, VoiceFrom.Chat))
        assertEquals(Sleepy, PearState.of(waits, quiet))
        assertEquals(Connecting, PearState.of(nothing, live(LiveVoicePhase.Connecting)))
        assertEquals(Muted, PearState.of(nothing, live(LiveVoicePhase.Muted)))
        assertEquals(Error, PearState.of(nothing, live(LiveVoicePhase.Error)))
    }

    @Test fun `a turn that waits to try again does nothing else, unless something of it still runs`() {
        assertEquals("it acted before", Sleepy, PearState.of(AssistantState(turn = waits.turn!!.copy(onPhone = true)), quiet))
        val runs = commands.turn!!.copy(waiting = true)
        assertEquals(Working, PearState.of(AssistantState(turn = runs), quiet))
        assertEquals(Acting, PearState.of(AssistantState(turn = runs.copy(onPhone = true)), quiet))
        val reads = turn.calling(call(AssistantToolKind.Read)).copy(waiting = true)
        assertEquals("a tool that only reads has no face of its own", Sleepy, PearState.of(AssistantState(turn = reads), quiet))
        assertEquals(Speaking, PearState.of(waits, speaking))
    }

    @Test fun `how a turn ended shows, but not one the user stopped`() {
        fun end(failure: String? = null, stopped: Boolean = false, offline: Boolean = false, took: Long = 0) = PearState.of(AssistantTurnEnd("/w", 1, false, "s1", failure, stopped, offline, took))
        assertEquals(Done, end())
        assertEquals(Done, end(took = 299_999))
        assertEquals(Celebrating, end(took = 300_000))
        assertEquals(Error, end(failure = "refused", took = 900_000))
        assertEquals(Sad, end(failure = "Unable to reach the model", offline = true))
        assertEquals(null, end(failure = "aborted", stopped = true, offline = true, took = 900_000))
    }

    @Test fun `a voice that has nothing to say yet hides nothing`() {
        val ready = VoiceState(ttsActive = true)
        assertEquals(Thinking, PearState.of(thinks, ready))
        assertEquals(Working, PearState.of(commands, ready))
        assertEquals("the turn is over: what is left is reading", Speaking, PearState.of(nothing, ready))
    }

    @Test fun `a command too quick to be seen shows for its moment`() {
        assertTrue(PearState.missed(commands = 1, seen = 0, wanted = Thinking))
        assertFalse("seen as it ran", PearState.missed(commands = 1, seen = 0, wanted = Working))
        assertFalse("nothing new", PearState.missed(commands = 1, seen = 1, wanted = Thinking))
        assertFalse("a new turn counts anew", PearState.missed(commands = 0, seen = 4, wanted = Thinking))
        assertFalse("what matters more is not held up", PearState.missed(commands = 1, seen = 0, wanted = Asking))
        val over = turn.calling(call(AssistantToolKind.Command)).answered("c1", "Thinking…").calling(call(AssistantToolKind.Read, "c2"))
        assertEquals("only commands count", 1, over.commands)
    }

    @Test fun `the calls themselves say when a command runs, whoever makes them`() {
        val both = turn.calling(call(AssistantToolKind.Read, "c2", "Read a.kt")).calling(call(AssistantToolKind.Command)).copy(terminal = AssistantTerminal("c1", "tab"))
        assertEquals("Run it", both.step)
        assertEquals(Working, PearState.of(AssistantState(turn = both), quiet))
        val reads = both.answered("c1", "Thinking…")
        assertEquals("one still reads", Thinking, PearState.of(AssistantState(turn = reads), quiet))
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
        val order = listOf(live(LiveVoicePhase.Connecting) to nothing, listening to nothing, speaking to nothing, quiet to acts, quiet to commands, quiet to waits, quiet to thinks)
        val shown = listOf(Connecting, Listening, Speaking, Acting, Working, Sleepy, Thinking)
        order.forEachIndexed { first, (voice, _) ->
            order.drop(first).forEach { (_, assistant) -> if (voice != quiet) assertEquals(shown[first], PearState.of(assistant, voice)) }
        }
        assertEquals(Acting, PearState.of(AssistantState(turn = turn.copy(onPhone = true).calling(call(AssistantToolKind.Command))), quiet))
    }

    @Test fun `a live talk shows what it does, and one muted or cut off does not hide the work`() {
        assertEquals(Listening, PearState.of(acts, live(LiveVoicePhase.Listening)))
        assertEquals("nobody talks", Idle, PearState.of(nothing, live(LiveVoicePhase.Awaiting)))
        assertEquals("nothing is heard yet", Connecting, PearState.of(acts, live(LiveVoicePhase.Connecting)))
        assertEquals(Speaking, PearState.of(acts, live(LiveVoicePhase.Speaking)))
        assertEquals(Thinking, PearState.of(nothing, live(LiveVoicePhase.Thinking)))
        listOf(LiveVoicePhase.Muted, LiveVoicePhase.Error, LiveVoicePhase.Thinking).forEach { phase ->
            assertEquals("$phase", Acting, PearState.of(acts, live(phase)))
            assertEquals("$phase", Working, PearState.of(commands, live(phase)))
        }
    }

    @Test fun `a finger, then what startled it, then a question, then what goes on, then what just happened, then rest`() {
        fun shown(going: PearState = Idle, asking: Boolean = false, finger: Boolean = false, flash: PearState? = null, moment: PearState? = null, resting: PearState? = null) =
            PearState.shown(going, asking, finger, flash, moment, resting)
        assertEquals(Pressed, shown(Acting, asking = true, finger = true, flash = Surprised, moment = Error, resting = Tucked))
        listOf(Surprised, Confused).forEach { assertEquals("over the microphone that listens again at once", it, shown(Listening, asking = true, flash = it, moment = Done)) }
        assertEquals(Asking, shown(Speaking, asking = true, moment = Error, resting = Tucked))
        assertEquals(Acting, shown(Acting, moment = Done, resting = Tucked))
        listOf(Sad, Error, Done, Celebrating, Excited, Hello, Happy).forEach { assertEquals(it, shown(moment = it, resting = Low)) }
        assertEquals(Low, shown(resting = Low))
        assertEquals(Idle, shown())
    }

    @Test fun `a state stays long enough to be seen, and what cannot wait comes at once`() {
        assertEquals(500, PearState.wait(Thinking, shownFor = 100, next = Acting))
        assertEquals(0, PearState.wait(Thinking, shownFor = 600, next = Acting))
        assertEquals(0, PearState.wait(Thinking, shownFor = 90_000, next = Done))
        listOf(Asking, Error, Surprised, Confused, Pressed, Idle, Hello).forEach { assertEquals("$it", 0, PearState.wait(Thinking, shownFor = 0, next = it)) }
        PearState.entries.mapNotNull { state -> state.lasts?.let { state to it } }.forEach { (state, lasts) ->
            assertEquals("$state is over: nothing waits for it", 0, PearState.wait(state, shownFor = lasts, next = Thinking))
        }
        assertEquals("the finger is gone", 0, PearState.wait(Pressed, shownFor = 80, next = Acting))
    }

    @Test fun `a screen reader hears what goes on, and that a question waits`() {
        assertEquals("iCode assistant", PearState.words(Idle, asking = false, moment = null))
        assertEquals("Assistant acting on the phone, tap to look in, a question waits", PearState.words(Acting, asking = true, moment = null))
        assertEquals("Assistant running a command", PearState.words(Working, asking = false, moment = Error))
        assertEquals("Assistant finished", PearState.words(Idle, asking = false, moment = Done))
        assertEquals("Assistant stopped with an error, tap to see why", PearState.words(Idle, asking = false, moment = Error))
        assertEquals("Assistant stopped, there is no internet, tap to see why", PearState.words(Idle, asking = false, moment = Sad))
        assertEquals("Assistant waiting to try again", PearState.words(Sleepy, asking = false, moment = null))
    }
}
