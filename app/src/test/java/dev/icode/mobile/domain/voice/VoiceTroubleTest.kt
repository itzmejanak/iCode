package dev.icode.mobile.domain.voice

import dev.icode.mobile.domain.BackgroundPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Why voice failed where it is used, and the one button that helps (docs/voice-and-phone-control.md). */
class VoiceTroubleTest {
    private val deepgram = SpeechProvider("d", SpeechProviderKind.Deepgram, "Deepgram", hasKey = true)
    private val using = VoiceState(providers = listOf(SpeechProvider.Android, deepgram), inUse = "d")

    private fun failed(failure: SpeechFailure, detail: String? = null, from: VoiceFrom = VoiceFrom.Chat, way: SpeechWay = SpeechWay.Listening): VoiceState {
        val words = SpeechRules.words(failure, deepgram, detail, way)
        return using.copy(heard = Heard(3, from, "", final = true, problem = words), failures = mapOf("d" to SpeechTrouble(failure, words, way)))
    }

    private fun VoiceState.trouble(from: VoiceFrom = VoiceFrom.Chat) = VoiceTrouble.of(this, "en-US", from)
    private fun VoiceState.ended(error: String? = heard?.problem, by: LiveVoiceTransport = LiveVoiceTransport.StreamingPipeline) =
        VoiceTrouble.live(copy(live = LiveVoiceState(LiveVoicePhase.Error, by, VoiceFrom.Chat, error = error)), "en-US")

    @Test fun `an account that is wrong is named, and Fix opens its page`() {
        assertEquals(VoiceTrouble("Deepgram refused the key", "It cannot listen now", VoiceHelp.Account, deepgram), failed(SpeechFailure.KeyRefused).trouble())
        assertEquals("Deepgram has no credit left", failed(SpeechFailure.NoCredit).trouble()?.title)
        assertEquals(BackgroundPlace.VoiceService, VoiceHelp.Account.place)
    }

    @Test fun `a service without its key is found out before it is asked`() {
        val keyless = using.copy(heard = Heard(3, VoiceFrom.Chat, "", final = true, problem = "Deepgram needs its API key"))
        assertEquals(VoiceHelp.Account, keyless.trouble()?.help)
    }

    @Test fun `what passes by itself is only tried again, and what cannot be done here has the Voice page`() {
        assertEquals(VoiceTrouble("It could not listen", "Deepgram is busy", VoiceHelp.Again, deepgram), failed(SpeechFailure.Busy).trouble())
        assertEquals(VoiceTrouble("It could not listen", "Deepgram cannot hear this language", VoiceHelp.Voice, deepgram), failed(SpeechFailure.Language).trouble())
        assertEquals("Fix", VoiceHelp.Voice.label)
    }

    @Test fun `it is said only where the microphone was tapped, and not when no word came`() {
        assertNull(failed(SpeechFailure.KeyRefused).trouble(VoiceFrom.Bubble))
        assertNull(using.copy(heard = Heard(3, VoiceFrom.Chat, "", final = true, problem = "Nothing was heard", wordless = true)).trouble())
        assertNull(using.copy(heard = Heard(3, VoiceFrom.Chat, "hello", final = true)).trouble())
    }

    @Test fun `what the phone refused is not put on the service that failed before`() {
        val refused = failed(SpeechFailure.KeyRefused).copy(heard = Heard(4, VoiceFrom.Chat, "", final = true, problem = "Microphone access is needed"))
        assertEquals(VoiceTrouble("It could not listen", "Microphone access is needed", help = null), refused.trouble())
    }

    @Test fun `over another app, a microphone that needs iCode on the screen has a button that opens it`() {
        val away = using.copy(heard = Heard(4, VoiceFrom.Bubble, "", final = true, problem = VoiceTrouble.AWAY))
        assertEquals(VoiceTrouble("It could not listen", "Open iCode once first", VoiceHelp.Open), away.trouble(VoiceFrom.Bubble))
        assertEquals(VoiceTrouble.AWAY to VoiceHelp.Open, using.ended(VoiceTrouble.AWAY)?.let { it.line to it.help })
        assertEquals(BackgroundPlace.Assistant, VoiceHelp.Open.place)
    }

    @Test fun `live voice says in one line why it ended`() {
        assertEquals("Deepgram refused the key" to VoiceHelp.Account, failed(SpeechFailure.KeyRefused, from = VoiceFrom.Live).ended()?.let { it.line to it.help })
        assertEquals("Deepgram is busy" to VoiceHelp.Again, failed(SpeechFailure.Busy, from = VoiceFrom.Live).ended()?.let { it.line to it.help })
        assertEquals("The assistant did not answer" to VoiceHelp.Again, using.ended("The assistant did not answer")?.let { it.line to it.help })
        assertNull(VoiceTrouble.live(using.copy(live = LiveVoiceState(LiveVoicePhase.Awaiting)), "en-US"))
    }

    @Test fun `OpenAI's live voice leads to the account whose key it used`() {
        val own = SpeechProvider("o", SpeechProviderKind.OpenAI, "Work", hasKey = true)
        val words = SpeechRules.words(SpeechFailure.KeyRefused, own, "HTTP 401", SpeechWay.Speaking)
        val speaks = using.copy(providers = using.providers + own, speaker = "o", failures = mapOf("o" to SpeechTrouble(SpeechFailure.KeyRefused, words, SpeechWay.Speaking)))
        assertEquals(VoiceTrouble("Work refused the key", "It cannot speak now", VoiceHelp.Account, own), speaks.ended(words, LiveVoiceTransport.OpenAiRealtime))
        val assistants = using.ended("OpenAI refused the key", LiveVoiceTransport.OpenAiRealtime)
        assertEquals(VoiceTrouble("OpenAI refused the key", "", VoiceHelp.Assistant), assistants)
    }
}
