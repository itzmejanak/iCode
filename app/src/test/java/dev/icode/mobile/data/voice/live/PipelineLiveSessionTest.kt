package dev.icode.mobile.data.voice.live

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AssistantApproval
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantTurn
import dev.icode.mobile.domain.AssistantTurnEnd
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.voice.Heard
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.VoiceFrom
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A live conversation (#67, #80): a sound never touches the assistant's work, and only words do. */
class PipelineLiveSessionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val state = ICodeStateHolder()
    private val microphone = MutableSharedFlow<LiveAudioFrame>(extraBufferCapacity = 256)

    /**
     * What the session asked of the assistant, the voice and the listener, in order. Like the lists
     * below it is walked here while the session writes it from its own thread.
     */
    private val asked = CopyOnWriteArrayList<String>()
    private val phases = CopyOnWriteArrayList<LiveVoicePhase>()
    private val completed = CopyOnWriteArrayList<String>()
    private val errors = CopyOnWriteArrayList<String>()
    private val cutIns = AtomicInteger()
    private var hearing = 0L

    /** The microphone is closed. */
    private val muted = MutableStateFlow(false)

    /** How often the session closed the microphone, and how many keep it open while nobody listens to it. */
    private val closed = AtomicInteger()
    private var idle = 1

    /** The listener opens the microphone by itself; false: the test says when ([hear]). */
    private var opens = true
    private var turns = 0

    /** Each time the user was said to speak, or no longer to. */
    private val voices: MutableList<Boolean> = CopyOnWriteArrayList()

    /** What the assistant does with words sent: by default it starts to work. */
    private var onSend: () -> Unit = {}

    private val session = PipelineLiveSession(
        snapshots = state.snapshot,
        assistantLive = state.assistantLive,
        listening = LiveListening(
            start = { lead ->
                hearing++
                if (opens) hear("", final = false)
                asked += if (!lead) "listen" else if (state.current.assistant.running || state.current.voice.speaking) "ask who" else "listen on"
            },
            stop = {},
        ),
        assistant = LiveAssistantBridge(
            send = { words ->
                val turn = AssistantTurn(null, "", "s", "Thinking…", aloud = true)
                state.update { it.copy(assistant = it.assistant.copy(session = "s", turn = turn, messages = it.assistant.messages + AssistantMessage.User(words))) }
                asked += "send $words"
                onSend()
            },
            stop = {
                asked += "stop"
                over()
            },
            answer = { intent ->
                asked += "answer ${(intent as ICodeIntent.AnswerAssistant).answer}"
                state.update { it.copy(assistant = it.assistant.copy(approval = null)) }
            },
        ),
        speech = object : LiveSpeech {
            override val rms = 0f
            override fun setVolume(gain: Float) = Unit
            override fun hold(on: Boolean) { asked += if (on) "hold" else "go on" }
            override fun pause(on: Boolean) = Unit
            override suspend fun hush(turn: Boolean) {
                asked += if (turn) "hush the turn" else "hush"
                speaking(false)
            }
        },
        microphone = { microphone.onCompletion { closed.incrementAndGet() } },
        muted = muted,
    )

    @After
    fun tearDown() = scope.cancel()

    private fun start(listener: SpeechProviderKind = SpeechProviderKind.Local) {
        idle = if (listener == SpeechProviderKind.Local) 1 else 0
        val provider = if (listener == SpeechProviderKind.Android) SpeechProvider.Android else SpeechProvider("l", listener, "Listener")
        state.update { it.copy(voice = it.voice.copy(providers = listOf(SpeechProvider.Android, provider).distinct(), inUse = provider.id)) }
        scope.launch {
            session.run(object : LiveTransportEvents {
                override fun onPhase(phase: LiveVoicePhase) { phases += phase }
                override fun onAecState(active: Boolean) = Unit
                override fun onVoice(speaks: Boolean) { voices += speaks }
                override fun onUserTranscript(text: String) = Unit
                override fun onAssistantTranscript(text: String) = Unit
                override fun onTurnCompleted(userText: String, assistantText: String) { completed += assistantText }
                override fun onCutIn() { cutIns.incrementAndGet() }
                override fun onError(message: String) { errors += message }
            })
        }
        until { "listen" in asked }
    }

    private fun until(what: () -> Boolean) = runBlocking { withTimeout(8_000) { while (!what()) delay(5) } }

    private fun hear(text: String, final: Boolean = true, problem: String? = null) =
        state.update { it.copy(voice = it.voice.copy(heard = Heard(hearing, VoiceFrom.Live, text, final, problem, wordless = problem == NOTHING))) }

    private fun speaking(on: Boolean) = state.update { it.copy(voice = it.voice.copy(speaking = on, ttsActive = on)) }

    private fun reply(text: String, vararg calls: AssistantCall) =
        state.update { it.copy(assistant = it.assistant.copy(messages = it.assistant.messages + AssistantMessage.Reply(text, calls.toList()))) }

    /** The turn is over. */
    private fun over(failure: String? = null) {
        turns++
        state.update { it.copy(assistant = it.assistant.copy(turn = null, approval = null, failure = failure, ended = AssistantTurnEnd(null, turns, false))) }
    }

    /** The user asks for [words], and the assistant begins. */
    private fun ask(words: String) {
        hear(words)
        until { "send $words" in asked }
        until { microphone.subscriptionCount.value > idle }
    }

    /** Someone or something sounds like speech for [frames] of 32 ms. */
    private fun sound(frames: Int) = repeat(frames) { microphone.tryEmit(LiveAudioFrame(FloatArray(512), 0.1f, 0.5f, 0.95f, aecActive = true, timestampNs = 0L)) }

    /** A sound long enough to ask who speaks; [then] what was recognized in it. */
    private fun interruptedBy(then: () -> Unit) {
        val before = asked.count { it == "ask who" }
        sound(12)
        until { asked.count { it == "ask who" } > before }
        then()
    }

    private fun nothing() = hear("", problem = NOTHING)

    /** The assistant asks to do something, and waits. */
    private fun question(always: Boolean = false, id: String = "q1") =
        state.update { it.copy(assistant = it.assistant.copy(approval = AssistantApproval(CALL.copy(id = id), "gradle test", always = always))) }

    /** The question is listened to for the [time]th time. */
    private fun untilHeard(time: Int = 1) {
        until { asked.count { it == "ask who" } == time }
        until { phases.last() == LiveVoicePhase.Listening }
    }

    @Test
    fun `it says that it listens once the microphone is open, not before`() {
        opens = false
        start()
        runBlocking { delay(100) }
        assertEquals(emptyList<LiveVoicePhase>(), phases.toList())
        hear("", final = false)
        until { phases.toList() == listOf(LiveVoicePhase.Listening) }
    }

    @Test
    fun `without a word it listens again, and a microphone that fails ends the talk`() {
        start()
        nothing()
        until { asked.toList() == listOf("listen", "listen on") }
        assertEquals(emptyList<String>(), errors.toList())
        hear("", problem = "Microphone access is needed")
        until { errors.toList() == listOf("Microphone access is needed") }
        assertFalse("it never listened then", phases.size > 2)
    }

    @Test
    fun `the phone's own microphone stays open from one hearing to the next`() {
        start()
        until { microphone.subscriptionCount.value == 1 }
        repeat(2) { nothing(); until { asked.count { it == "listen on" } == it + 1 } }
        ask("Hi")
        reply("Hello!")
        over()
        until { completed.isNotEmpty() && asked.last() == "listen" }
        assertEquals("only who watched for an interruption is gone", 1, closed.get())
        assertEquals(1, microphone.subscriptionCount.value)
    }

    @Test
    fun `it tells when the user begins to speak, before there is a word, and muted no longer`() {
        start()
        until { microphone.subscriptionCount.value == 1 }
        sound(2)
        runBlocking { delay(50) }
        assertEquals("a click is not a voice", emptyList<Boolean>(), voices.toList())
        sound(4)
        until { voices.toList() == listOf(true) }
        muted.value = true
        session.onMuteChanged(true)
        until { voices.toList() == listOf(true, false) }
    }

    @Test
    fun `a recognizer with a microphone of its own has it alone`() {
        start(SpeechProviderKind.Android)
        nothing()
        until { "listen on" in asked }
        assertEquals(0, microphone.subscriptionCount.value)
    }

    @Test
    fun `with the microphone closed nobody is heard, the work goes on, and then it listens again`() {
        start()
        ask("Fix the build")
        reply("Looking.", CALL)
        muted.value = true
        until { microphone.subscriptionCount.value == 0 }
        speaking(true)
        sound(12)
        runBlocking { delay(150) }
        assertFalse("ask who" in asked)
        assertTrue(state.current.assistant.running)
        assertEquals("that it talks is told all the same", LiveVoicePhase.Speaking, phases.last())
        speaking(false)
        reply("Fixed.")
        over()
        until { completed.toList() == listOf("Fixed.") && phases.last() == LiveVoicePhase.Muted }
        assertEquals("not a hearing began meanwhile", 1, asked.count { it.startsWith("listen") })
        muted.value = false
        until { asked.count { it == "listen" } == 2 && phases.last() == LiveVoicePhase.Listening }
        until { microphone.subscriptionCount.value == 1 }
    }

    @Test
    fun `a noise pauses the voice, and the assistant goes on with its work and its sentence`() {
        start()
        ask("Fix the build")
        reply("Looking.", CALL)
        speaking(true)
        interruptedBy(::nothing)
        until { asked.last() == "go on" }
        assertTrue(state.current.assistant.running)
        assertFalse("stop" in asked)
        assertFalse(asked.any { it.startsWith("hush") })
        // And again, while it works without a word.
        speaking(false)
        interruptedBy(::nothing)
        until { asked.count { it == "go on" } == 2 }
        assertTrue(state.current.assistant.running)
        assertEquals(listOf("send Fix the build"), asked.filter { it.startsWith("send") })
        assertEquals("a noise cuts nobody short", 0, cutIns.get())
    }

    @Test
    fun `a short sound does not even pause it`() {
        start()
        ask("Fix the build")
        speaking(true)
        sound(6)
        runBlocking { delay(150) }
        assertFalse("hold" in asked)
        assertFalse("ask who" in asked)
    }

    @Test
    fun `an okay is no order, but answers a question`() {
        start()
        ask("Clean up")
        reply("Working on it.")
        speaking(true)
        interruptedBy { hear("Okay.") }
        until { asked.last() == "go on" }
        assertTrue(state.current.assistant.running)
        reply("Shall I delete the old branch?")
        interruptedBy { hear("Yes.") }
        until { "send Yes." in asked }
    }

    @Test
    fun `stop stops the work, and it listens`() {
        start()
        ask("Fix the build")
        reply("Looking.", CALL)
        speaking(true)
        interruptedBy { hear("Stop!") }
        until { "stop" in asked && asked.last() == "listen" }
        assertTrue(asked.indexOf("hush the turn") < asked.indexOf("stop"))
        assertEquals(1, cutIns.get())
    }

    @Test
    fun `what is said while it works waits until the work is done`() {
        start()
        ask("Fix the build")
        reply("Looking.", CALL)
        speaking(true)
        interruptedBy { hear("Then run the tests") }
        until { asked.last() == "go on" }
        assertFalse("stop" in asked)
        assertTrue(state.current.assistant.running)
        interruptedBy { hear("and commit") }
        until { asked.count { it == "go on" } == 2 }
        speaking(false)
        reply("Fixed.")
        over()
        until { "send Then run the tests and commit" in asked }
        assertEquals(listOf("Fixed."), completed.toList())
    }

    @Test
    fun `what is said over an answer replaces it`() {
        start()
        ask("Explain coroutines")
        reply("Coroutines are light threads")
        speaking(true)
        interruptedBy { hear("Shorter please") }
        until { "send Shorter please" in asked }
        assertTrue(asked.indexOf("stop") < asked.indexOf("send Shorter please"))
        assertEquals(1, cutIns.get())
    }

    @Test
    fun `a tap silences the voice, and the work goes on`() {
        start()
        ask("Fix the build")
        reply("Looking.", CALL)
        speaking(true)
        until { phases.last() == LiveVoicePhase.Speaking }
        session.interrupt()
        until { "ask who" in asked }
        nothing()
        until { asked.last() == "go on" }
        assertTrue("hush the turn" in asked)
        assertEquals("the tap counts, the silence after it does not", 1, cutIns.get())
        assertFalse("stop" in asked)
        assertTrue(state.current.assistant.running)
    }

    @Test
    fun `a tap while it only thinks cancels, as the screen says`() {
        start()
        ask("Fix the build")
        until { phases.last() == LiveVoicePhase.Thinking }
        session.interrupt()
        until { "stop" in asked && asked.last() == "listen" }
        assertEquals("nobody was cut short: the turn says that it was stopped", 0, cutIns.get())
    }

    @Test
    fun `a recognizer with a microphone of its own is given only so long to hear a word`() {
        start(SpeechProviderKind.Android)
        ask("Fix the build")
        speaking(true)
        // No word comes, and Android does not say so.
        interruptedBy {}
        until { asked.last() == "go on" }
        assertTrue(state.current.assistant.running)
        assertFalse("stop" in asked)
        runBlocking { withTimeout(2_000) { microphone.subscriptionCount.first { it > 0 } } }
    }

    @Test
    fun `turn after turn it listens again, and says each answer once`() {
        start()
        ask("Hi")
        reply("Hello!")
        speaking(true)
        until { LiveVoicePhase.Speaking in phases }
        over()
        speaking(false)
        until { completed.toList() == listOf("Hello!") && asked.count { it == "listen" } == 2 }
        ask("Bye")
        reply("See you.")
        over()
        until { completed.toList() == listOf("Hello!", "See you.") }
    }

    @Test
    fun `a turn that fails says why, and repeats no earlier answer`() {
        reply("Old reply")
        onSend = { over(failure = "Network timeout") }
        start()
        hear("New prompt")
        until { errors.isNotEmpty() }
        assertEquals(listOf("Network timeout"), errors.toList())
        assertEquals(emptyList<String>(), completed.toList())
    }

    @Test
    fun `a question is listened to by itself, and yes or no answers it while the work stays`() {
        start()
        ask("Fix the build")
        question()
        untilHeard()
        hear("Yes, please.")
        until { "answer Allow" in asked }
        until { phases.last() == LiveVoicePhase.Thinking }
        question(id = "q2")
        untilHeard(2)
        hear("नहीं")
        until { "answer Deny" in asked }
        assertTrue("it goes on without it", state.current.assistant.running)
        assertFalse("stop" in asked)
        assertEquals(listOf("send Fix the build"), asked.filter { it.startsWith("send") })
        assertEquals(0, cutIns.get())
    }

    @Test
    fun `nobody answers, and it listens on for as long as it waits`() {
        start()
        ask("Fix the build")
        question()
        untilHeard()
        nothing()
        until { asked.count { it == "ask who" } == 2 }
        hear("Hmm")
        until { asked.count { it == "ask who" } == 3 }
        assertFalse(asked.any { it.startsWith("answer") || it == "stop" })
        assertEquals("waiting for the user, not at work", LiveVoicePhase.Listening, phases.last())
    }

    @Test
    fun `other words take the place of the question, and are sent at once`() {
        start()
        ask("Fix the build")
        reply("Looking.", CALL)
        question()
        untilHeard()
        hear("Open Maps instead")
        until { "send Open Maps instead" in asked }
        assertTrue(asked.indexOf("stop") in 0 until asked.indexOf("send Open Maps instead"))
        assertFalse(asked.any { it.startsWith("answer") })
    }

    @Test
    fun `what only a tap allows no voice does, but it may be refused`() {
        start()
        ask("Remove Maps")
        question(always = true)
        untilHeard()
        hear("Yes")
        until { asked.count { it == "ask who" } == 2 }
        assertFalse(asked.any { it.startsWith("answer") })
        assertTrue(state.current.assistant.running)
        hear("No")
        until { "answer Deny" in asked }
    }

    @Test
    fun `stop to a question stops the work`() {
        start()
        ask("Fix the build")
        question()
        untilHeard()
        hear("Stop")
        until { "stop" in asked && asked.last() == "listen" }
    }

    @Test
    fun `answered by a tap, it no longer listens for an answer, and a tap at the question cancels nothing`() {
        start()
        ask("Fix the build")
        question()
        untilHeard()
        session.interrupt()
        runBlocking { delay(100) }
        assertFalse("stop" in asked)
        state.update { it.copy(assistant = it.assistant.copy(approval = null)) }
        until { phases.last() == LiveVoicePhase.Thinking }
        runBlocking { delay(100) }
        assertTrue(state.current.assistant.running)
        assertFalse("the tap at the question is spent", "stop" in asked)
        assertEquals(1, asked.count { it == "ask who" })
    }

    @Test
    fun `it is read to its end first, and its own words heard back are no answer`() {
        start()
        ask("Fix the build")
        speaking(true)
        question()
        runBlocking { delay(900) }
        assertFalse("ask who" in asked)
        speaking(false)
        untilHeard()
        hear("make this change gradle test")
        until { asked.count { it == "ask who" } == 2 }
        assertFalse(asked.any { it.startsWith("answer") || it.startsWith("send make") })
    }

    @Test
    fun `with the microphone closed a question waits, and is listened to once it is open`() {
        start()
        ask("Fix the build")
        muted.value = true
        question()
        runBlocking { delay(900) }
        assertFalse("ask who" in asked)
        muted.value = false
        untilHeard()
        hear("Okay")
        until { "answer Allow" in asked }
    }

    private companion object {
        const val NOTHING = "Nothing was heard"
        val CALL = AssistantCall("c1", "run_command", "{}", "Run gradle", AssistantToolKind.Change)
    }
}
