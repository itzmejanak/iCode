package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AssistantTurn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What every turn tells the page, whoever answers: that it waits to try again, and how it ended. */
class AssistantPageTest {
    @get:Rule val temp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val state = ICodeStateHolder()
    private var offline = false
    private val page by lazy { AssistantPage(state, scope, AssistantChats(AssistantChatStore(temp.newFolder()))) { offline } }
    private val turn get() = state.current.assistant.turn

    @After fun stop() = scope.cancel()

    private fun begin() = page.state { it.copy(turn = AssistantTurn(null, "Home", "s1", THINKING)) }

    private fun end(failure: String?, stopped: Boolean = false) = begin().let {
        page.ended(null, "s1", failure, stopped, began = System.currentTimeMillis() - 1_000)
        state.current.assistant.ended!!
    }

    @Test fun `a wait of known length ends by itself, any other with what comes next`() {
        begin()
        page.waits(1_150, THINKING) { "Retrying in ${it}s…" }
        val said = linkedSetOf<String>()
        val until = System.currentTimeMillis() + 5_000
        while (turn?.waiting == true && System.currentTimeMillis() < until) { turn?.takeIf { it.waiting }?.let { said += it.step }; Thread.sleep(5) }
        assertEquals("it counts down", listOf("Retrying in 2s…", "Retrying in 1s…"), said.toList())
        assertEquals(THINKING to false, turn?.let { it.step to it.waiting })
        // A new wait has nothing to do with the end of the one before.
        page.waits(150, THINKING) { "Retrying in ${it}s…" }
        page.waits(null, THINKING) { "Reconnecting…" }
        Thread.sleep(300)
        assertEquals("Reconnecting…" to true, turn?.let { it.step to it.waiting })
        page.live(null, "s1", "", "Hello", THINKING)
        assertFalse(turn!!.waiting)
    }

    @Test fun `a turn that fails says whether there was internet, and one that does not is not asked`() {
        assertFalse(end("The model refused").offline)
        offline = true
        assertTrue(end("Unable to reach the model").run { failed && offline })
        assertFalse(end(null).offline)
        assertFalse(end("aborted", stopped = true).failed)
        assertNull(turn)
        assertTrue(end(null).took >= 1_000)
    }

    private companion object { const val THINKING = "Thinking…" }
}
