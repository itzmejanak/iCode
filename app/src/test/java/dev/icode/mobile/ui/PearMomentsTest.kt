package dev.icode.mobile.ui

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantTurn
import dev.icode.mobile.domain.AssistantTurnEnd
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.voice.Heard
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What just happened is told once, by a fact, and gone when the user looks or something new begins. */
class PearMomentsTest {
    private val moments = PearMoments()
    private var snapshot = ICodeStateHolder.emptySnapshot()

    /** What startles it as the app changes so; it has passed before the next. */
    private fun after(change: (ICodeSnapshot) -> ICodeSnapshot): PearState? {
        snapshot = change(snapshot)
        moments.news(snapshot)
        return moments.flash.also { moments.over() }
    }

    private fun ended(number: Int, stopped: Boolean) = after { it.copy(assistant = AssistantState(ended = AssistantTurnEnd("/w", number, false, "s1", stopped = stopped))) }

    private fun cutIn() = after { it.copy(voice = it.voice.copy(cutIns = it.voice.cutIns + 1)) }

    private fun heard(id: Long, from: VoiceFrom, text: String = "", final: Boolean = true) =
        after { it.copy(voice = it.voice.copy(heard = Heard(id, from, text, final, wordless = final && text.isEmpty()))) }

    @Test fun `what happened before it was there is no news`() {
        snapshot = snapshot.copy(
            assistant = AssistantState(ended = AssistantTurnEnd("/w", 7, false, "s1", stopped = true)),
            voice = VoiceState(cutIns = 3, heard = Heard(4, VoiceFrom.Bubble, "", final = true, wordless = true)),
        )
        assertNull(after { it })
        assertNull("nor the second time", after { it })
    }

    @Test fun `stopped, or cut short while it talks, it is surprised, once`() {
        after { it }
        assertNull(ended(1, stopped = false))
        assertEquals(PearState.Surprised, ended(2, stopped = true))
        assertNull(after { it })
        assertEquals(PearState.Surprised, cutIn())
        assertNull(after { it })
    }

    @Test fun `a hearing without a word confuses it, words and one that still listens do not`() {
        after { it }
        assertNull(heard(1, VoiceFrom.Bubble, final = false))
        assertEquals(PearState.Confused, heard(1, VoiceFrom.Bubble))
        assertNull(after { it })
        assertEquals("each time the user asks it to listen", PearState.Confused, heard(2, VoiceFrom.Bubble))
        assertNull(heard(3, VoiceFrom.Bubble, "turn on the light"))
        assertNull("a provider's test is not the assistant's", heard(4, VoiceFrom.Test))
    }

    @Test fun `in a live talk silence confuses it once, until something is said again`() {
        after { it }
        assertEquals(PearState.Confused, heard(1, VoiceFrom.Live))
        assertNull(heard(2, VoiceFrom.Live))
        assertNull(heard(3, VoiceFrom.Live, "hello"))
        assertEquals(PearState.Confused, heard(4, VoiceFrom.Live))
    }

    @Test fun `how a turn ended stays until something new begins or the user looks`() {
        val end = AssistantTurnEnd("/w", 1, false, "s1", failure = "No")
        after { it.copy(assistant = AssistantState(ended = end)) }
        moments.ended(end, seen = false)
        moments.news(snapshot)
        assertEquals(PearState.Error, moments.last)
        moments.ended(AssistantTurnEnd("/w", 2, false, "s1"), seen = true)
        assertNull("the user saw a later one end", moments.last)
        moments.ended(end, seen = false)
        moments.news(snapshot.copy(assistant = AssistantState(turn = AssistantTurn("/w", "w", "s1", "Thinking…"), ended = end)))
        assertNull("the next one has begun", moments.last)
        moments.greet()
        assertEquals(PearState.Hello, moments.last)
        moments.over()
        assertTrue(moments.none)
    }
}
