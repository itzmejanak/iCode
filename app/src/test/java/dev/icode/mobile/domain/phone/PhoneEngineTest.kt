package dev.icode.mobile.domain.phone

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a batch goes on, and when it stops: with a phone that does what each test says. */
class PhoneEngineTest {
    private var now = 0L
    private val phone = Phone()

    @Test
    fun `every step is done, and each that shows on the screen is proven before the next`() = runBlocking {
        val run = run(type(1), PhoneStep.Scroll(PhoneDirection.Down), type(2, submit = true), tap(3))
        assertEquals(listOf("act type 1", "act scroll", "prove scroll briefly", "act type 2", "prove type 2 briefly", "act tap 3", "prove tap 3"), phone.log)
        assertEquals(4, run.report.completed)
        assertNull(run.report.stoppedReason)
        assertEquals("rests since the last step was proven", 900L, run.restsAt)
    }

    @Test
    fun `a permission dialog that appears on the way is not touched, nor is anything after it`() = runBlocking {
        phone.onAct = { if (it == "tap 2") throw PhoneException("That is Android's permission dialog: only the user answers it") }
        val run = run(tap(1), tap(2), type(3))
        assertTrue("act type 3" !in phone.log && "prove tap 2" !in phone.log)
        assertEquals(1, run.report.completed)
        assertEquals("step 2: That is Android's permission dialog: only the user answers it", run.report.stoppedReason)
        assertNull("what is on the screen was not waited for", run.restsAt)
    }

    @Test
    fun `a tap that is not confirmed ends the batch and is not counted`() = runBlocking {
        phone.proofs["tap 1"] = PhoneProof.None
        val run = run(tap(1), type(2))
        assertEquals(listOf("act tap 1", "prove tap 1 briefly"), phone.log)
        assertEquals(0, run.report.completed)
        assertEquals("step 1: [1] c1: did tap 1", run.report.stoppedReason)
    }

    @Test
    fun `a control that is not there stops it before the first is touched, one on the screen a key leads to is looked for then`() = runBlocking {
        phone.missing += 2
        assertTrue(runCatching { run(tap(1), tap(2)) }.exceptionOrNull() is PhoneException)
        assertTrue(phone.log.isEmpty())
        phone.onArrival = { phone.missing.clear() }
        val run = run(tap(1), PhoneStep.Key(PhoneKey.Back), tap(2))
        assertEquals(3, run.report.completed)
        assertEquals(listOf("prove key Back briefly", "arrived", "act tap 2"), phone.log.subList(3, 6))
    }

    @Test
    fun `a field that lost its text again keeps the button from being tapped, and is told of at the end`() = runBlocking {
        phone.lost["type 1"] = { { "" } }
        val sent = run(type(1), type(2), tap(3))
        assertTrue("act tap 3" !in phone.log)
        assertTrue(sent.report.stoppedReason!!.startsWith("step 3: [1] c1 lost its text again"))
        assertEquals("[1] c1 did not keep the text", run(type(1), type(2)).report.stoppedReason)
    }

    @Test
    fun `a field written twice has to hold the second text, not the first`() = runBlocking {
        var writes = 0
        phone.onAct = { if (it == "type 1") writes++ }
        // Each text is gone as soon as the next one is written.
        phone.lost["type 1"] = { val mine = writes; { if (writes == mine) null else "the later text" } }
        val run = run(type(1), type(1), tap(2))
        assertNull(run.report.stoppedReason)
        assertEquals(3, run.report.completed)
        phone.lost["type 1"] = { { "" } }
        assertEquals("[1] c1 did not keep the text", run(type(1), type(1)).report.stoppedReason)
    }

    @Test
    fun `it ends when its time is up, and says how far it was when the user stops it`() = runBlocking {
        phone.onAct = { now += 5_000L }
        val run = run(type(1), type(2), type(3), type(4))
        assertEquals(3, run.report.completed)
        assertEquals("its time was up", run.report.stoppedReason)
        phone.onAct = { if (it == "type 2") throw CancellationException("stopped") }
        assertTrue(runCatching { run(type(1), type(2)) }.exceptionOrNull() is CancellationException)
        assertEquals("1/2", phone.interrupted)
    }

    @Test
    fun `nothing is done in an app the user was not asked about, which a key led to`() = runBlocking {
        val steps = listOf(tap(1), PhoneStep.Key(PhoneKey.Home), tap(2))
        phone.front = "com.launcher"
        val stopped = PhoneEngine { now }.run(steps, phone) { app -> "$app was not asked about".takeIf { app != "com.chat" } }
        assertTrue("act tap 2" !in phone.log)
        assertEquals("the key was pressed", 2, stopped.report.completed)
        assertEquals("step 2: com.launcher was not asked about", stopped.report.stoppedReason)
        phone.front = "com.chat"
        assertNull(PhoneEngine { now }.run(steps, phone) { app -> "$app was not asked about".takeIf { app != "com.chat" } }.report.stoppedReason)
    }

    private suspend fun run(vararg steps: PhoneStep) = PhoneEngine { now }.run(steps.toList(), phone)

    private fun tap(element: Int) = PhoneStep.Tap(element)

    private fun type(element: Int, submit: Boolean = false) = PhoneStep.Type(element, "text", submit = submit)

    private class Phone : PhoneEngine.Phone {
        val log = mutableListOf<String>()
        val missing = mutableSetOf<Int>()
        val proofs = mutableMapOf<String, PhoneProof>()
        /** Asked when a field is written: what then tells whether it lost its text. */
        val lost = mutableMapOf<String, () -> () -> String?>()
        var onAct: (String) -> Unit = {}
        var onArrival: () -> Unit = {}
        var interrupted: String? = null
        var front = "com.chat"

        override fun name(number: Int): String = if (number in missing) throw PhoneException("no element $number") else "[$number] c$number"

        override suspend fun act(step: PhoneStep, again: Boolean): PhoneEngine.Act {
            val name = when (step) {
                is PhoneStep.Tap -> "tap ${step.element}"
                is PhoneStep.Type -> "type ${step.element}"
                is PhoneStep.Scroll -> "scroll"
                is PhoneStep.Key -> "key ${step.key}"
                is PhoneStep.Wait -> "wait"
            }
            onAct(name)
            log += "act $name"
            return PhoneEngine.Act("did $name", lost[name]?.invoke() ?: { null }.takeIf { step is PhoneStep.Type }) { between ->
                log += "prove $name" + if (between) " briefly" else ""
                PhoneEngine.Outcome("did $name", proofs[name] ?: PhoneProof.Seen.takeIf { step is PhoneStep.Tap }, at = 900L)
            }
        }

        override suspend fun arrived(): String { log += "arrived"; onArrival(); return front }

        override fun interrupted(completed: Int, total: Int) { interrupted = "$completed/$total" }
    }
}
