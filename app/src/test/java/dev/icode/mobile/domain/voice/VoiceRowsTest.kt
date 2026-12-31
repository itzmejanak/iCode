package dev.icode.mobile.domain.voice

import dev.icode.mobile.domain.LocalModelIntent
import dev.icode.mobile.domain.SetupIntent
import dev.icode.mobile.domain.SpeechIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the rows of voice say, what can be chosen, and what a choice does (docs/voice-and-phone-control.md). */
class VoiceRowsTest {
    private val turn = LocalModelCatalog.SMART_TURN_ID
    private val english = LocalModelCatalog.byId(LocalModelCatalog.ENGLISH_STT)!!
    private val german = LocalModelCatalog.knowing("de").first()
    private val kokoro = LocalModelCatalog.byId(LocalModelCatalog.KOKORO_EN_TTS)!!
    private val local = SpeechProvider("s-1", SpeechProviderKind.Local, "On this phone")
    private val deepgram = SpeechProvider("s-2", SpeechProviderKind.Deepgram, "Deepgram", hasKey = true)

    private fun voice(vararg here: String, listener: SpeechProvider = local, speaker: SpeechProvider = SpeechProvider.Android, downloads: List<LocalModelDownloadState> = emptyList(), language: String? = null) =
        VoiceState(
            providers = listOf(SpeechProvider.Android, local, deepgram).map { if (it.id == listener.id) listener else if (it.id == speaker.id) speaker else it },
            inUse = listener.id, speaker = speaker.id, language = language, localModels = LocalVoiceInventory(here.toSet(), downloads),
        )

    private fun VoiceState.rows(wished: String? = null) = VoiceRows(this, "en-US", wished)

    private fun VoiceRows.says(way: SpeechWay) = row(way).let { Triple(it.title, it.words, it.standing) }

    @Test
    fun `this phone's row says which model listens, and how it stands`() {
        val listening = SpeechWay.Listening
        assertEquals(Triple("On this phone", "TinyASR · offline", VoiceStanding.Ready), voice(turn, english.id).rows().says(listening))
        assertEquals(Triple("On this phone", "TinyASR · 40 MB", VoiceStanding.ToGet), voice().rows().says(listening))
        val coming = LocalModelDownloadState(english.id, 0.5f, totalMb = 40)
        assertEquals(Triple("On this phone", "TinyASR · 20 of 40 MB", VoiceStanding.Coming(0.5f)), voice(downloads = listOf(coming)).rows().says(listening))
        assertEquals(VoiceStanding.Failed(0.5f), voice(downloads = listOf(coming.copy(error = "timeout"))).rows().row(listening).standing)
    }

    @Test
    fun `an account that needs the user is broken for both ways, a busy line for none`() {
        val refused = SpeechTrouble(SpeechFailure.KeyRefused, "Deepgram refused the key", SpeechWay.Listening)
        val state = voice(listener = deepgram, speaker = deepgram)
        SpeechWay.entries.forEach { way ->
            val row = state.copy(failures = mapOf(deepgram.id to refused)).rows().row(way)
            assertEquals(Triple("Deepgram", "Refused the key", VoiceStanding.Broken), Triple(row.title, row.words, row.standing))
        }
        val busy = SpeechTrouble(SpeechFailure.Busy, "Deepgram is busy", SpeechWay.Listening)
        assertEquals(VoiceStanding.Ready, state.copy(failures = mapOf(deepgram.id to busy)).rows().row(SpeechWay.Listening).standing)
        assertEquals("Needs its API key", voice(listener = deepgram.copy(hasKey = false)).rows().row(SpeechWay.Listening).words)
    }

    @Test
    fun `a language no recognizer here knows is Android's to hear, and the row says why`() {
        val rows = voice(turn, english.id, language = "ne").rows()
        assertEquals(VoiceWho.Service(SpeechProvider.Android), rows.who(SpeechWay.Listening))
        assertEquals("Nepali is not on the phone yet", rows.row(SpeechWay.Listening).words)
        assertEquals(SpeechProvider.Android, voice(turn, english.id, language = "ne").serving(SpeechWay.Listening, "en-US"))
        assertEquals("Its room can be freed", listOf(english), rows.others())
        assertTrue(voice(turn, english.id).rows().others().isEmpty())
    }

    @Test
    fun `a voice that does not speak the language says so`() {
        val rows = voice(kokoro.id, speaker = local.copy(voiceModel = kokoro.id), language = "de").rows()
        assertEquals(Triple("On this phone", "Kokoro · speaks no German", VoiceStanding.Unfit), rows.says(SpeechWay.Speaking))
        val answer = rows.here(SpeechWay.Speaking).first { (it.row.who as? VoiceWho.Here)?.model == kokoro }
        assertTrue(answer.row.words, answer.row.words.endsWith("English only"))
        assertEquals("Nothing is wrong with one that is only offered", VoiceStanding.Ready, answer.row.standing)
    }

    @Test
    fun `the sheet has all who can, one of them chosen, and what is not in use can go`() {
        val large = LocalModelCatalog.byId(LocalModelCatalog.PARAKEET_EN_STT)!!
        val rows = voice(turn, english.id, large.id).rows()
        val here = rows.here(SpeechWay.Listening)
        assertEquals(LocalModelCatalog.knowing("en-US").map { it.label } + "Android", here.map { it.row.title })
        assertEquals(listOf(english.label), here.filter { it.chosen }.map { it.row.title })
        assertEquals(listOf(large.label), here.filter { it.spare }.map { it.row.title })
        assertEquals("Ready · 40 MB".substringBefore(" ·"), here.first { it.chosen }.row.words.substringBefore(" ·"))
        assertEquals("Phone's voice", rows.here(SpeechWay.Speaking).first().row.title)
        assertEquals(listOf("Deepgram"), rows.services(SpeechWay.Listening).map { it.row.title })
    }

    @Test
    fun `a choice does what it says and nothing more, and stops what is not needed now`() {
        val coming = voice(downloads = listOf(LocalModelDownloadState(english.id, 0.5f))).rows()
        val android = VoiceWho.Service(SpeechProvider.Android)
        assertEquals(emptyList<Any>(), coming.choose(SpeechWay.Listening, VoiceWho.Here(english)))
        assertEquals(listOf(SpeechIntent.Use(SpeechProvider.ANDROID, SpeechWay.Listening), LocalModelIntent.CancelDownload(english.id)), coming.choose(SpeechWay.Listening, android))
        assertEquals("Choosing downloads nothing", listOf(SpeechIntent.UseHere(kokoro.id)), coming.choose(SpeechWay.Speaking, VoiceWho.Here(kokoro)))
        assertEquals(SetupIntent.ListenHere(english.id), coming.bring(english))
        assertEquals(LocalModelIntent.Download(kokoro.id), coming.bring(kokoro))
    }

    @Test
    fun `another language lets go of a recognizer on its way that does not know it, and this phone still is to listen`() {
        val coming = voice(listener = SpeechProvider.Android, downloads = listOf(LocalModelDownloadState(english.id, 0.5f))).rows(wished = english.id)
        assertEquals(VoiceWho.Here(english), coming.who(SpeechWay.Listening))
        assertEquals(
            listOf(SpeechIntent.ChooseLanguage("de"), SpeechIntent.Use(local.id, SpeechWay.Listening), LocalModelIntent.CancelDownload(english.id)), coming.speak("de"),
        )
        assertEquals(listOf(SpeechIntent.ChooseLanguage("es")), coming.speak("es"))
    }

    @Test
    fun `until it is here, Android listens where it is tried out, and the bar says so`() {
        val rows = voice().rows()
        assertEquals(SpeechProvider.Android, rows.trying)
        assertEquals("Android listens until it is here", rows.until)
        val ready = voice(turn, english.id, speaker = local.copy(voiceModel = kokoro.id)).rows()
        assertEquals(SpeechProviderKind.Local, ready.trying.kind)
        assertEquals("The phone's voice until it is here", ready.until)
        assertNull(voice(turn, english.id).rows().until)
    }

    @Test
    fun `the languages say what each takes on this phone, and nothing where another listens`() {
        val rows = voice(turn, english.id).rows()
        assertEquals("Ready", rows.takes("en"))
        assertEquals("${german.sizeMb} MB", rows.takes("de"))
        assertEquals("Android", rows.takes("ne"))
        assertNull(voice(listener = deepgram).rows().takes("de"))
    }

    @Test
    fun `a draft shows a choice, and the state it was made from stays`() {
        val now = VoiceState()
        val draft = now.with(SpeechWay.Listening, VoiceWho.Here(english)).with(SpeechWay.Speaking, VoiceWho.Here(kokoro))
        assertEquals(VoiceWho.Here(english), VoiceRows(draft, "en-US").who(SpeechWay.Listening))
        assertEquals(VoiceWho.Here(kokoro), VoiceRows(draft, "en-US").who(SpeechWay.Speaking))
        assertEquals(1, draft.providers.count { it.kind == SpeechProviderKind.Local })
        assertFalse(now.providers.any { it.kind == SpeechProviderKind.Local })
    }
}
