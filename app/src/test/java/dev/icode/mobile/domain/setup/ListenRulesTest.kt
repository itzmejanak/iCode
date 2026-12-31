package dev.icode.mobile.domain.setup

import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalVoiceInventory
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a tap on the microphone asks first, and for whom it asks nothing. */
class ListenRulesTest {
    private val small = LocalModelCatalog.byId(LocalModelCatalog.ENGLISH_STT)!!
    private val large = LocalModelCatalog.byId(LocalModelCatalog.PARAKEET_EN_STT)!!
    private val turn = LocalModelCatalog.SMART_TURN_ID
    private val local = SpeechProvider("s-1", SpeechProviderKind.Local, "On this phone")

    private fun at(here: Set<String> = emptySet(), listener: SpeechProvider? = null, chosen: Boolean = listener != null, setup: SetupState = SetupState()): ICodeSnapshot =
        ICodeStateHolder.emptySnapshot().run {
            copy(
                setup = setup.copy(loaded = true),
                voice = voice.copy(
                    localModels = LocalVoiceInventory(here), listenerChosen = chosen,
                    providers = listOfNotNull(SpeechProvider.Android, listener), inUse = listener?.id ?: SpeechProvider.ANDROID,
                ),
            )
        }

    @Test
    fun `who never chose is offered the phone's own, once`() {
        val offer = ListenRules.ask(at(), "en-US") as ListenAsk.Offer
        assertEquals(small, offer.model)
        assertEquals(false, offer.works)
        assertTrue((ListenRules.ask(at(setup = SetupState(known = true)), "en-US") as ListenAsk.Offer).works)
        assertNull(ListenRules.ask(at(setup = SetupState(listeningAnswered = true)), "en-US"))
        assertNull(ListenRules.ask(at(chosen = true), "en-US"))
    }

    @Test
    fun `a language it does not know, and a voice that works, are left alone`() {
        assertNull(ListenRules.ask(at(), "fil-PH"))
        assertNull(ListenRules.ask(at(setOf(turn, large.id), local.copy(model = large.id)), "en-US"))
        assertNull(ListenRules.ask(at(listener = SpeechProvider("s-2", SpeechProviderKind.AssemblyAI, "AssemblyAI")), "en-US"))
    }

    @Test
    fun `one chosen and not here is brought where the microphone is`() {
        assertEquals(small, ListenRules.ask(at(listener = local), "en-US")?.model)
        val waits = ListenRules.ask(at(setup = SetupState(wishes = SetupWishes(listening = small.id))), "en-US") as ListenAsk.Wait
        assertTrue(waits.state is PartState.Coming)
    }

    @Test
    fun `a small one is offered beside a large one, then the large one's room`() {
        val both = setOf(turn, large.id, small.id)
        assertEquals(ListenRules.Smaller(small, large, inUse = false, language = null), ListenRules.smaller(at(setOf(turn, large.id), local.copy(model = large.id)), "en-US"))
        assertEquals(ListenRules.Smaller(small, large, inUse = true, language = null), ListenRules.smaller(at(both, local.copy(model = small.id)), "en-US"))
        assertNull(ListenRules.smaller(at(setOf(turn, small.id), local.copy(model = small.id)), "en-US"))
        assertNull(ListenRules.smaller(at(), "en-US"))
    }
}
