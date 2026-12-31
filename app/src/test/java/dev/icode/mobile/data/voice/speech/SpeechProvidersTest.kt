package dev.icode.mobile.data.voice.speech

import dev.icode.mobile.data.assistant.InMemoryPreferences
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AssistantProvider
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.SpeechIntent
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalVoiceInventory
import dev.icode.mobile.domain.voice.SpeechFailure
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.domain.voice.SpeechTrouble
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceChoices
import dev.icode.mobile.domain.voice.VoiceRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The speech providers' store and owner (docs/voice-and-phone-control.md): keys sealed, refusals in the page's words. */
class SpeechProvidersTest {
    private val preferences = InMemoryPreferences()
    private var decryptable = true
    private val store = SpeechProviderStore(preferences, { "sealed:$it" }, { secret -> secret.removePrefix("sealed:").takeIf { decryptable } })
    private val stateHolder = ICodeStateHolder()
    private val providers = SpeechProviders(store, stateHolder, CoroutineScope(SupervisorJob() + Dispatchers.Default)) { id -> "sk-assistant".takeIf { id == "p-1" } }
    private val assembly = SpeechProvider("", SpeechProviderKind.AssemblyAI, "AssemblyAI")

    @Test
    fun `a key is sealed, never in a provider, and given only for a hearing`() {
        val saved = providers.save(assembly, "aai-secret").getOrThrow()
        assertTrue(saved.id.startsWith("s-"))
        assertTrue(saved.hasKey)
        assertEquals("sealed:aai-secret", preferences.getString("key.${saved.id}", null))
        assertFalse(preferences.all.values.any { it.toString() == "aai-secret" })
        assertEquals(saved to "aai-secret", providers.connection(saved.id, SpeechWay.Listening).getOrThrow())
        assertEquals(listOf(SpeechProvider.Android, saved), stateHolder.current.voice.providers)
    }

    @Test
    fun `the on-device provider 1_3_0 saved goes by its new name, and a second one is refused`() {
        providers.save(SpeechProvider("", SpeechProviderKind.Local, "On-device (Local)"), key = null).getOrThrow()
        assertEquals("On this phone is already there: change that one", providers.save(SpeechProvider("", SpeechProviderKind.Local, "Offline"), key = null).exceptionOrNull()?.message)
        assertEquals(listOf("On this phone"), store.providers().filter { it.kind == SpeechProviderKind.Local }.map { it.name })
    }

    @Test
    fun `several of this phone kept by 1_5_1 become one, which listens and speaks as they did`() {
        val old = InMemoryPreferences()
        old.edit()
            .putString("providers", """[{"id":"s-1","kind":"Local","name":"On this phone","model":"stt-tiny-en-es-it-pt"},{"id":"s-2","kind":"Local","name":"Reader","voiceModel":"tts-piper","speed":1.25},{"id":"s-3","kind":"Deepgram","name":"Deepgram"}]""")
            .putString("inUse", "s-1").putString("speaker", "s-2").commit()
        SpeechProviderStore(old, { it }, { it }).run {
            oneHere()
            val here = providers().single { it.kind == SpeechProviderKind.Local }
            assertEquals("s-1" to "s-1", inUse() to speaker())
            assertEquals("stt-tiny-en-es-it-pt", here.model)
            assertEquals("tts-piper" to 1.25f, here.voiceModel to here.speed)
            assertTrue(providers().any { it.id == "s-3" })
        }
    }

    @Test
    fun `a model of this phone chosen makes its provider, and serves its way`() {
        val (small, voice) = listOf(LocalModelCatalog.ENGLISH_STT, LocalModelCatalog.KOKORO_EN_TTS).map { LocalModelCatalog.byId(it)!! }
        providers.useHere(small).getOrThrow()
        providers.useHere(voice).getOrThrow()
        val here = store.providers().single { it.kind == SpeechProviderKind.Local }
        assertEquals(small.id to voice.id, here.model to here.voiceModel)
        assertEquals(here.id to here.id, store.inUse() to store.speaker())
        // Another model has voices of its own.
        providers.save(here.copy(voice = "af_bella"), key = null).getOrThrow()
        providers.useHere(voice).getOrThrow()
        assertEquals("af_bella", store.providers().last().voice)
        providers.useHere(LocalModelCatalog.byId(LocalModelCatalog.PIPER_TTS)!!).getOrThrow()
        assertNull(store.providers().last().voice)
    }

    @Test
    fun `saved without a new key keeps the old one`() {
        val saved = providers.save(assembly, "aai-secret").getOrThrow()
        providers.save(saved.copy(model = "universal-3-6"), key = null).getOrThrow()
        assertEquals("aai-secret", store.key(saved.id))
        assertEquals("universal-3-6", store.providers().last().modelUsed)
    }

    @Test
    fun `a key this phone cannot decrypt is forgotten, and a hearing asks for it`() {
        val saved = providers.save(assembly, "aai-secret").getOrThrow()
        decryptable = false
        assertEquals("AssemblyAI needs its API key", providers.connection(saved.id, SpeechWay.Listening).exceptionOrNull()?.message)
        assertFalse(store.providers().last().hasKey)
    }

    @Test
    fun `what the page refuses, it says`() {
        assertEquals("Enter AssemblyAI's API key", providers.save(assembly, null).exceptionOrNull()?.message)
        assertEquals("Name the provider", providers.save(assembly.copy(name = " "), "k").exceptionOrNull()?.message)
        providers.save(assembly, "k").getOrThrow()
        assertEquals("Another provider is called AssemblyAI", providers.save(assembly, "k").exceptionOrNull()?.message)
        assertEquals("Write the language as a tag: en, or en-US", providers.chooseLanguage("English").exceptionOrNull()?.message)
        assertEquals("There is no speech provider s-0", providers.save(assembly.copy(id = "s-0"), "k").exceptionOrNull()?.message)
        assertEquals("Android's recognizer and voice cannot be removed", providers.remove(SpeechProvider.ANDROID).exceptionOrNull()?.message)
        assertEquals(2, store.providers().size)
    }

    @Test
    fun `the one in use listens, and once it is removed Android's does`() {
        val saved = providers.save(assembly, "k").getOrThrow()
        assertEquals(SpeechProvider.ANDROID, stateHolder.current.voice.inUse)
        providers.use(saved.id, SpeechWay.Listening).getOrThrow()
        assertEquals(saved.id, stateHolder.current.voice.inUse)
        assertEquals(saved.id, providers.connection(null, SpeechWay.Listening).getOrThrow().first.id)
        providers.remove(saved.id).getOrThrow()
        assertEquals(SpeechProvider.ANDROID, stateHolder.current.voice.inUse)
        assertNull(preferences.getString("key.${saved.id}", null))
    }

    @Test
    fun `Android's speaks until another is chosen, and removing that one gives each way it served back`() {
        val saved = providers.save(assembly, "k").getOrThrow()
        assertEquals(SpeechProvider.ANDROID, store.speaker())
        store.use(saved.id, SpeechWay.Speaking)
        providers.use(saved.id, SpeechWay.Listening).getOrThrow()
        assertEquals(saved.id, store.speaker())
        assertEquals(saved.id, stateHolder.current.voice.chosen(SpeechWay.Listening).id)
        assertEquals(saved to "k", providers.connection(null, SpeechWay.Listening).getOrThrow())
        providers.remove(saved.id).getOrThrow()
        assertEquals(SpeechProvider.ANDROID, store.speaker())
        assertEquals(SpeechProvider.ANDROID, store.inUse())
        assertEquals(SpeechProvider.ANDROID, stateHolder.current.voice.speaker)
    }

    @Test
    fun `the speaking fields are kept, and a voice choice survives the listening one`() {
        val saved = store.save(assembly.copy(voice = " aai-jane ", voiceModel = "assemblyai-tts-1", speed = 1.25f), "k")
        assertEquals(Triple("aai-jane", "assemblyai-tts-1", 1.25f), Triple(saved.voice, saved.voiceModel, saved.speed))
        store.use(saved.id, SpeechWay.Speaking)
        store.use(SpeechProvider.ANDROID, SpeechWay.Listening)
        assertEquals(saved.id, store.speaker())
        store.use(SpeechProvider.ANDROID, SpeechWay.Speaking)
        assertEquals(SpeechProvider.ANDROID, store.speaker())
    }

    @Test
    fun `a way a kind does not serve, and a field it does not take, are refused in its words`() {
        val azure = providers.save(SpeechProvider("", SpeechProviderKind.Azure, "Azure AI Speech", region = "eastus"), "k").getOrThrow()
        assertEquals("Azure AI Speech cannot listen yet: choose it for reading aloud", providers.connection(azure.id, SpeechWay.Listening).exceptionOrNull()?.message)
        assertEquals(SpeechProvider.ANDROID, store.inUse())
        val openAi = SpeechProvider("", SpeechProviderKind.OpenAI, "OpenAI")
        assertEquals("OpenAI has no voice nova", providers.save(openAi.copy(voice = "nova"), "k").exceptionOrNull()?.message)
        assertEquals("AssemblyAI reads at one speed", providers.save(assembly.copy(speed = 1.25f), "k").exceptionOrNull()?.message)
        assertEquals("Google Cloud has no models to choose for reading aloud", providers.save(SpeechProvider("", SpeechProviderKind.Google, "Google Cloud", voiceModel = "x"), "k").exceptionOrNull()?.message)
        assertEquals("Deepgram reads at 0.75×, Normal, 1.25×, 1.5×", providers.save(SpeechProvider("", SpeechProviderKind.Deepgram, "Deepgram", speed = 2f), "k").exceptionOrNull()?.message)
        // An account's own AssemblyAI voice is named by its slug.
        assertEquals("my-voice", providers.save(assembly.copy(voice = "my-voice"), "k").getOrThrow().voice)
        assertEquals("Android's voice is chosen in Android's settings", providers.save(SpeechProvider.Android.copy(voice = "x"), null).exceptionOrNull()?.message)
        assertEquals(SpeechProvider.Android, providers.connection(null, SpeechWay.Speaking).getOrThrow().first)
    }

    @Test
    fun `a kind that only reads aloud is chosen for speaking, in its region, on its servers`() {
        val azure = SpeechProvider("", SpeechProviderKind.Azure, "Azure AI Speech")
        assertEquals("Enter Azure AI Speech's region: eastus, for one", providers.save(azure, "k").exceptionOrNull()?.message)
        assertEquals("Write the region in lower case, as eastus is", providers.save(azure.copy(region = "East US"), "k").exceptionOrNull()?.message)
        val saved = providers.save(azure.copy(region = "westeurope", voice = "en-US-JennyNeural"), "k").getOrThrow()
        assertEquals("westeurope.tts.speech.microsoft.com", SpeechRules.where(saved, SpeechWay.Speaking))
        assertEquals("Azure AI Speech cannot listen yet: choose it for reading aloud", providers.use(saved.id, SpeechWay.Listening).exceptionOrNull()?.message)
        providers.use(saved.id, SpeechWay.Speaking).getOrThrow()
        assertEquals(saved to "k", providers.connection(null, SpeechWay.Speaking).getOrThrow())
        val eleven = SpeechProvider("", SpeechProviderKind.ElevenLabs, "ElevenLabs")
        assertEquals("api.elevenlabs.io", VoiceRules.host(eleven))
        assertEquals("api.eu.residency.elevenlabs.io", VoiceRules.host(eleven.copy(region = "api.eu.residency.elevenlabs.io")))
        assertTrue(providers.save(eleven.copy(region = "evil.example"), "k").exceptionOrNull()?.message.orEmpty().startsWith("ElevenLabs's servers are api.elevenlabs.io, "))
        assertEquals("Google Cloud has one place: it takes no region", providers.save(SpeechProvider("", SpeechProviderKind.Google, "Google Cloud", region = "eu"), "k").exceptionOrNull()?.message)
    }

    @Test
    fun `Android's has nothing to change`() {
        assertEquals(SpeechProvider.Android, providers.save(SpeechProvider.Android.copy(name = "Mine"), null).getOrThrow())
        assertEquals(listOf(SpeechProvider.Android), store.providers())
        assertEquals(SpeechProvider.Android to null, providers.connection(SpeechProvider.ANDROID, SpeechWay.Listening).getOrThrow())
    }

    @Test
    fun `the language is one for all, and stays when who listens changes`() {
        providers.start()
        assertNull(stateHolder.current.voice.language)
        providers.handle(SpeechIntent.ChooseLanguage(" de-DE "))
        assertEquals("de-DE", stateHolder.current.voice.language)
        // As the microphone's question brings the phone's own recognizer: it once forgot the language.
        providers.hearWith("stt-tiny-fr-de").getOrThrow()
        providers.listenHere().getOrThrow()
        providers.start()
        assertEquals("de-DE", providers.language())
        providers.chooseLanguage(null).getOrThrow()
        assertNull(stateHolder.current.voice.language)
    }

    @Test
    fun `the languages of 1_5_1 become one, once`() {
        fun moved(phone: String = "en-US", vararg kept: Pair<String, String>): String? {
            val old = InMemoryPreferences().apply { edit().apply { kept.forEach { (key, value) -> putString(key, value) } }.commit() }
            return SpeechProviderStore(old, { it }, { it }).run {
                oneLanguage(phone)
                val first = language()
                assertFalse(old.contains("androidLanguage"))
                // Done once: the phone's language may change after it, and the user's choice stays.
                oneLanguage("xx")
                assertEquals(first, language())
                first
            }
        }
        val both = "providers" to """[{"id":"s-1","kind":"Local","name":"On this phone","language":"hi"},{"id":"s-2","kind":"Google","name":"Google Cloud","language":"de-DE"}]"""
        val plain = "providers" to """[{"id":"s-1","kind":"Local","name":"On this phone"}]"""
        assertNull("Nothing was set", moved())
        assertEquals("fr", moved(kept = arrayOf("androidLanguage" to "fr")))
        assertEquals("Who listens goes first", "hi", moved(kept = arrayOf(both, "inUse" to "s-1", "speaker" to "s-2", "androidLanguage" to "fr")))
        assertEquals("then who speaks", "de-DE", moved(kept = arrayOf(both, "inUse" to "android", "speaker" to "s-2")))
        assertEquals("Being brought, it is not chosen yet", "hi", moved(kept = arrayOf(both)))
        assertNull("One who chose Android keeps the phone's", moved(kept = arrayOf(both, "inUse" to "android")))
        assertEquals("The phone's own took Nepali for English", "en", moved("ne-NP", plain, "inUse" to "s-1"))
        assertNull("Android knows more languages", moved("ne-NP", plain, "inUse" to "android"))
        assertNull(moved("de-DE", plain, "inUse" to "s-1"))
    }

    @Test
    fun `who listened removed, this phone listens where its recognizer is here, else Android`() {
        val here = LocalModelCatalog.byId(LocalModelCatalog.ENGLISH_STT)!!
        providers.chooseLanguage("en").getOrThrow()
        providers.useHere(here).getOrThrow()
        val local = providers.inUse()
        val first = providers.save(assembly, "k").getOrThrow()
        providers.use(first.id, SpeechWay.Listening).getOrThrow()
        providers.remove(first.id).getOrThrow()
        assertEquals("Its recognizer is not here", SpeechProvider.ANDROID, providers.inUse())
        stateHolder.update { it.copy(voice = it.voice.copy(localModels = LocalVoiceInventory(setOf(LocalModelCatalog.SMART_TURN_ID, here.id)))) }
        val second = providers.save(assembly, "k").getOrThrow()
        providers.use(second.id, SpeechWay.Listening).getOrThrow()
        providers.remove(second.id).getOrThrow()
        assertEquals(local, providers.inUse())
    }

    @Test
    fun `a new provider saved from its page is the one its page shows`() {
        providers.handle(SpeechIntent.Edit(assembly, SpeechWay.Listening))
        assertEquals(SpeechWay.Listening, stateHolder.current.voice.editingFor)
        providers.handle(SpeechIntent.Save(assembly, "k"))
        val shown = stateHolder.current.voice.editing
        assertTrue(shown?.id.orEmpty().startsWith("s-"))
        assertTrue(shown?.hasKey == true)
    }

    @Test
    fun `a hearing's failure is kept for its page and the agent, and a good one clears it`() {
        val busy = SpeechTrouble(SpeechFailure.Busy, "Speech recognition is busy: try again", SpeechWay.Listening)
        providers.served("s-1", SpeechWay.Listening, busy)
        assertEquals(mapOf("s-1" to busy), stateHolder.current.voice.failures)
        providers.served("s-1", SpeechWay.Speaking, null)
        assertEquals("That it speaks says nothing of its listening", mapOf("s-1" to busy), stateHolder.current.voice.failures)
        providers.served("s-1", SpeechWay.Listening, null)
        assertTrue(stateHolder.current.voice.failures.isEmpty())
        providers.served("s-1", SpeechWay.Listening, SpeechTrouble(SpeechFailure.KeyRefused, "AssemblyAI refused the key", SpeechWay.Listening))
        providers.served("s-1", SpeechWay.Speaking, null)
        assertTrue("An account serves both ways", stateHolder.current.voice.failures.isEmpty())
    }

    @Test
    fun `a new key clears what the old one failed with`() {
        val saved = providers.save(assembly, "wrong").getOrThrow()
        providers.served(saved.id, SpeechWay.Listening, SpeechTrouble(SpeechFailure.KeyRefused, "AssemblyAI refused the key", SpeechWay.Listening))
        providers.save(saved.copy(model = "universal-3-6"), key = null).getOrThrow()
        assertEquals(setOf(saved.id), stateHolder.current.voice.failures.keys)
        providers.save(saved, "right").getOrThrow()
        assertTrue(stateHolder.current.voice.failures.isEmpty())
    }

    @Test
    fun `voices a service listed are asked for again after another language or another key`() {
        val saved = providers.save(assembly, "k").getOrThrow()
        fun list() = stateHolder.update { it.copy(voice = it.voice.copy(choices = mapOf(saved.id to VoiceChoices(problem = "No answer")))) }
        list()
        providers.save(saved.copy(model = "universal-3-6"), key = null).getOrThrow()
        assertEquals(setOf(saved.id), stateHolder.current.voice.choices.keys)
        providers.save(saved, "new").getOrThrow()
        assertTrue(stateHolder.current.voice.choices.isEmpty())
        list()
        providers.chooseLanguage("de").getOrThrow()
        assertTrue(stateHolder.current.voice.choices.isEmpty())
    }

    @Test
    fun `an OpenAI provider may use the assistant's OpenAI key, linked and never copied`() {
        stateHolder.update { it.copy(assistant = it.assistant.copy(settings = it.assistant.settings.copy(providers = listOf(AssistantProvider("p-1", AssistantProviderKind.OpenAI, "OpenAI", null, hasKey = true, models = emptyList()))))) }
        val openAi = SpeechProvider("", SpeechProviderKind.OpenAI, "OpenAI", keyFrom = "p-1")
        val saved = providers.save(openAi, key = null).getOrThrow()
        assertEquals("p-1", saved.keyFrom)
        assertFalse(saved.hasKey)
        assertEquals("sk-assistant", providers.connection(saved.id, SpeechWay.Listening).getOrThrow().second)
        assertFalse(preferences.all.values.any { it.toString().contains("sk-assistant") })
        // A key of its own given, the link goes.
        val own = providers.save(saved, "sk-own").getOrThrow()
        assertNull(own.keyFrom)
        assertEquals("sk-own", providers.connection(own.id, SpeechWay.Listening).getOrThrow().second)
        assertEquals("The assistant has no OpenAI provider p-9 with a key", providers.save(own.copy(keyFrom = "p-9"), null).exceptionOrNull()?.message)
        assertEquals("Only OpenAI can use the assistant's key", providers.save(assembly.copy(keyFrom = "p-1"), null).exceptionOrNull()?.message)
    }
}
