package dev.icode.mobile.domain.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The voices of who speaks, as their row and sheet show them. */
class SpeakerVoicesTest {
    private val kokoro = LocalModelCatalog.byId(LocalModelCatalog.KOKORO_EN_TTS)!!
    private val eleven = SpeechProvider("s-1", SpeechProviderKind.ElevenLabs, "ElevenLabs", voice = "v-9", hasKey = true)

    private fun of(provider: SpeechProvider, here: Set<String> = emptySet(), choices: VoiceChoices? = null, language: String? = null) = SpeakerVoices.of(
        VoiceState(
            providers = listOf(SpeechProvider.Android, provider).distinctBy { it.id }, speaker = provider.id, language = language,
            localModels = LocalVoiceInventory(here), choices = listOfNotNull(choices?.let { provider.id to it }).toMap(),
        ),
        "en-US",
    )

    @Test
    fun `this phone's voices have names once their model is here`() {
        val local = SpeechProvider("s-2", SpeechProviderKind.Local, "On this phone", voiceModel = kokoro.id, voice = "af_bella")
        assertNull("Android's voice stands in, and has nothing to choose", of(local))
        val here = of(local, setOf(kokoro.id))!!
        assertEquals("Bella" to "American, female", here.chosen.name to here.words)
        assertEquals(kokoro.speakers.size, here.voices.size)
        assertEquals("af_sky", here.use("af_sky").provider.voice)
        assertNull(of(SpeechProvider.Android))
        assertNull("A single voice is no choice", of(local.copy(voiceModel = LocalModelCatalog.PIPER_TTS, voice = null), setOf(LocalModelCatalog.PIPER_TTS)))
    }

    @Test
    fun `voices still asked for keep the one in use in sight, and so do those that did not come`() {
        val asked = of(eleven)!!
        assertTrue(asked.asked)
        assertEquals("Your voice" to "Asking for its voices…", asked.chosen.name to asked.words)
        val missing = of(eleven, choices = VoiceChoices(problem = "ElevenLabs refused the key"))!!
        assertTrue(missing.missing)
        assertFalse(missing.asked)
        assertTrue(missing.voices.any { it.id == "v-9" })
        val here = of(eleven, choices = VoiceChoices(voices = listOf(VoiceOption("v-9", "Rachel"), VoiceOption("v-8", "Adam"))))!!
        assertEquals(listOf("Default", "Rachel", "Adam"), here.voices.map { it.name })
        assertEquals("Rachel" to "1 of 3 voices", here.chosen.name to here.words)
        assertNull("Default is the service's own", here.use("").provider.voice)
    }

    @Test
    fun `a voice bound to a language gives way to one that speaks it`() {
        val deepgram = SpeechProvider("s-3", SpeechProviderKind.Deepgram, "Deepgram", voice = "aura-2-thalia-en", hasKey = true)
        assertEquals("aura-2-thalia-en", VoiceRules.voiceUsed(deepgram, "en-US"))
        val german = VoiceRules.voiceUsed(deepgram, "de")
        assertTrue("$german", german!!.endsWith("-de"))
        assertEquals(german, of(deepgram, language = "de")?.chosen?.id)
    }

    @Test
    fun `an account's own voice is taken by its name`() {
        val own = of(SpeechProvider("s-4", SpeechProviderKind.AssemblyAI, "AssemblyAI", voice = "my-voice", hasKey = true))!!
        assertTrue(own.own)
        assertEquals(VoiceName("my-voice", "my-voice", "A voice of your own"), own.chosen)
    }
}
