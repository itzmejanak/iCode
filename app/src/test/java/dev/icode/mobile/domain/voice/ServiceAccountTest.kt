package dev.icode.mobile.domain.voice

import dev.icode.mobile.domain.SpeechIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a cloud service's page says and allows (design/v2/settings/Voice Settings Redesign.html, "A cloud service"). */
class ServiceAccountTest {
    private val deepgram = SpeechProvider("s-1", SpeechProviderKind.Deepgram, "Deepgram", hasKey = true)
    private val eleven = SpeechProvider("s-2", SpeechProviderKind.ElevenLabs, "ElevenLabs", hasKey = true)
    private val server = SpeechProvider("s-3", SpeechProviderKind.OpenAICompatible, "Your own server", address = "https://speech.example.org/v1")
    private val local = SpeechProvider("s-9", SpeechProviderKind.Local, SpeechProviderKind.Local.label)
    private val voice = VoiceState(language = "en", providers = listOf(SpeechProvider.Android, local, deepgram, eleven, server), inUse = "s-1", speaker = "s-2")

    private fun new(kind: SpeechProviderKind, typed: ServiceTyped = ServiceTyped(), key: Boolean = false, voice: VoiceState = VoiceState()) = ServiceAccount(voice, null, SpeechProvider("", kind, kind.label), typed, key)
    private fun kept(provider: SpeechProvider, typed: ServiceTyped = ServiceTyped(), key: Boolean = false, voice: VoiceState = this.voice) = ServiceAccount(voice, provider, provider, typed, key)
    private fun failing(provider: SpeechProvider, failure: SpeechFailure) = voice.copy(failures = mapOf(provider.id to SpeechTrouble(failure, "", SpeechWay.Listening)))

    @Test
    fun `a new one needs its key and says where the voice will go`() {
        val empty = new(SpeechProviderKind.Deepgram)
        assertEquals("Add its account", empty.words)
        assertFalse(empty.savable)
        assertNull("Nothing is wrong before anything is typed", empty.wrong(SpeechField.Key))
        assertTrue(new(SpeechProviderKind.Deepgram, key = true).savable)
        assertEquals("Your voice goes to api.deepgram.com", empty.goes(SpeechWay.Listening))
        assertEquals("Your answers go to api.elevenlabs.io", new(SpeechProviderKind.ElevenLabs).goes(SpeechWay.Speaking))
        assertEquals("Your answers go to Azure AI Speech", new(SpeechProviderKind.Azure, ServiceTyped(region = "eastus")).goes(SpeechWay.Speaking))
        assertEquals("Your voice goes to your server", new(SpeechProviderKind.OpenAICompatible).goes(SpeechWay.Listening))
        assertEquals("Deepgram 2", new(SpeechProviderKind.Deepgram, voice = voice).provider.name)
    }

    @Test
    fun `an address is wrong only once it can not become right`() {
        fun typed(address: String) = new(SpeechProviderKind.OpenAICompatible, ServiceTyped(address = address))
        listOf("", "h", "https:/", "http://127.0", "https://a.org").forEach { assertNull(it, typed(it).wrong(SpeechField.Address)) }
        listOf("ftp://a", "http://a.org", "a.org").forEach { assertEquals(it, "Use https:// (http only to this phone)", typed(it).wrong(SpeechField.Address)) }
        assertTrue("A key only if it needs one", typed("https://a.org").savable)
        val azure = new(SpeechProviderKind.Azure, key = true)
        assertNull(azure.wrong(SpeechField.Region))
        assertFalse(azure.savable)
        assertEquals("Write the region in lower case, as eastus is", new(SpeechProviderKind.Azure, ServiceTyped(region = "East US"), key = true).wrong(SpeechField.Region))
    }

    @Test
    fun `only what is typed waits to be saved, and typed back it is what it was`() {
        assertEquals("Listens and speaks", kept(deepgram).words)
        assertEquals("Speaks", kept(eleven).words)
        assertFalse(kept(server).changed)
        assertFalse(kept(server, ServiceTyped(address = " ${server.address} ", model = "")).changed)
        val typed = kept(server, ServiceTyped(model = "whisper-large-v3"))
        assertTrue(typed.changed && typed.savable)
        assertEquals("whisper-large-v3", typed.provider.model)
        assertTrue(kept(deepgram, key = true).savable)
    }

    @Test
    fun `a refused key stands at its field until another is typed, and an empty account at the key`() {
        val refused = kept(deepgram, voice = failing(deepgram, SpeechFailure.KeyRefused))
        assertEquals("Deepgram refused this key", refused.wrong(SpeechField.Key))
        assertTrue(refused.keyless)
        assertFalse("There is nothing to save yet", refused.savable)
        assertNull(kept(deepgram, key = true, voice = failing(deepgram, SpeechFailure.KeyRefused)).wrong(SpeechField.Key))
        assertEquals("Deepgram needs an API key", kept(deepgram.copy(hasKey = false)).wrong(SpeechField.Key))
        val broke = kept(deepgram, voice = failing(deepgram, SpeechFailure.NoCredit))
        assertEquals("Its account has no credit left", broke.owes)
        assertFalse(broke.keyless)
        assertFalse("It passes by itself", kept(deepgram, voice = failing(deepgram, SpeechFailure.Busy)).keyless)
    }

    @Test
    fun `its models are named, those its API lists are asked for, and a server's are typed`() {
        val hears = kept(deepgram).models(SpeechWay.Listening)!!
        assertEquals("nova-3", hears.chosen.label)
        assertEquals(listOf("nova-3", "nova-2"), hears.options.map { it.id })
        assertNull("Its voice has no model of its own", kept(deepgram).models(SpeechWay.Speaking))
        assertNull(kept(server).models(SpeechWay.Listening))
        assertEquals(SpeechIntent.Save(deepgram.copy(model = "nova-2"), null), kept(deepgram).use(SpeechWay.Listening, "nova-2"))
        assertEquals("The first is its own choice", SpeechIntent.Save(deepgram, null), kept(deepgram.copy(model = "nova-2")).use(SpeechWay.Listening, "nova-3"))
        val chosen = eleven.copy(voiceModel = "eleven_v3")
        fun of(choices: VoiceChoices?) = kept(chosen, voice = voice.copy(choices = listOfNotNull(choices).associateBy { chosen.id })).models(SpeechWay.Speaking)!!
        assertTrue(of(null).asked)
        assertEquals("eleven_v3", of(null).chosen.label)
        assertTrue(of(VoiceChoices(problem = "no")).missing)
        val listed = of(VoiceChoices(models = listOf(VoiceOption("eleven_multilingual_v2", "Eleven Multilingual v2"), VoiceOption("eleven_v3", "Eleven v3"))))
        assertEquals("Eleven v3", listed.chosen.label)
        assertEquals(listOf("Default", "Eleven Multilingual v2", "Eleven v3"), listed.options.map { it.label })
    }

    @Test
    fun `removing says what goes and who does it then`() {
        assertEquals("Its key is forgotten. Android listens again.", kept(deepgram).removed("en"))
        val ready = voice.copy(localModels = LocalVoiceInventory(setOf(LocalModelCatalog.SMART_TURN_ID, LocalModelCatalog.ENGLISH_STT)))
        assertEquals("Its key is forgotten. This phone listens again.", kept(deepgram, voice = ready).removed("en"))
        assertEquals("Its key is forgotten. The phone's voice speaks again.", kept(eleven).removed("en"))
        assertEquals("Its key is forgotten. Android listens and the phone's voice speaks again.", kept(deepgram, voice = voice.copy(speaker = "s-1")).removed("en"))
        assertEquals("Its settings are forgotten.", kept(server).removed("en"))
    }
}
