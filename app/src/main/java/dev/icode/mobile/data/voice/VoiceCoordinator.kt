package dev.icode.mobile.data.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import dev.icode.mobile.data.assistant.SharedPreferencesAssistantProviderStore
import dev.icode.mobile.data.phone.PhoneForegroundService
import dev.icode.mobile.data.runtime.TerminalSessionManager
import dev.icode.mobile.data.voice.live.FullDuplexAudioSession
import dev.icode.mobile.data.voice.live.LiveAssistantBridge
import dev.icode.mobile.data.voice.live.LiveListening
import dev.icode.mobile.data.voice.live.LiveSpeech
import dev.icode.mobile.data.voice.live.LiveVoiceCoordinator
import dev.icode.mobile.data.voice.local.LocalVoice
import dev.icode.mobile.data.voice.speech.*
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.*
import dev.icode.mobile.domain.notices.VoiceNotices
import dev.icode.mobile.domain.voice.*
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Voice in and out (docs/voice-and-phone-control.md), one per process; never logs speech. */
internal class VoiceCoordinator(
    context: Context,
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
    private val assistantBridge: LiveAssistantBridge = LiveAssistantBridge(),
) {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val iCodeOnScreen = TerminalSessionManager.get(app).screenVisible
    private val reader = SpokenTurn()

    /** The speech providers' owner: the pages' and the agent's (docs/voice-and-phone-control.md). */
    val providers = SpeechProviders(SpeechProviderStore(app), stateHolder, scope, assistantKey = ::assistantKey)

    private val _level = MutableStateFlow(0f)

    /** Live microphone sound level (`0f..1f`) while listening; `0f` at rest. */
    val level: StateFlow<Float> = _level

    /** The assistant's providers' keys, read only: an OpenAI speech provider may use one (docs/voice-and-phone-control.md). */
    private val assistantKeys by lazy { SharedPreferencesAssistantProviderStore(app) }
    private var listenRequest: Job? = null

    /** The microphone everyone who listens on this phone shares: the offline recognizer, and who watches for an interruption. */
    private val capture: FullDuplexAudioSession = FullDuplexAudioSession(app, scope, muted = { live.isMuted }, plain = { live.besideOthers && (engines.held || !stateHolder.current.voice.ttsPlaybackActive) }, onLevel = { if (!voice.speaking) _level.value = it })
    private val local = LocalVoice(app, stateHolder, scope, capture)
    private val engines: SpeechEngines = SpeechEngines(
        app, scope,
        onLevel = { _level.value = it },
        onOutputLevel = { if (voice.speaking) _level.value = it },
        localSpeech = local::engine,
        localVoice = local.synthesis,
    )
    private val hearings: SpeechHearings = SpeechHearings(
        scope,
        refusal = ::refusal,
        use = { id ->
            providers.connection(id, SpeechWay.Listening).map { (provider, key) ->
                SpeechUse(provider, engines.of(provider, key), SpeechRequest(language = provider.language, model = provider.modelUsed))
            }
        },
        heard = { change ->
            update { state ->
                val next = change(state.heard)
                if (next == null || next.final) _level.value = 0f
                state.copy(heard = next)
            }
        },
        ended = { provider, failure ->
            _level.value = 0f
            providers.heard(provider.id, failure)
        },
        blocked = { sessions.active && !engines.held },
    )

    private val focus = VoiceFocus(app, pause = { engines.hold(VoiceHold.OtherSound, it) }, lost = ::silence)
    private val sessions: VoiceSessions = VoiceSessions(
        scope,
        use = { id ->
            providers.connection(id, SpeechWay.Speaking).mapCatching { (provider, key) ->
                val voice = VoiceRules.voiceUsed(provider, Locale.getDefault().toLanguageTag())
                val request = VoiceRequest(voice, provider.voiceModelUsed, provider.language, provider.speed, communication = live.active)
                VoiceUse(provider, engines.voiceOf(provider, key, request.communication), request)
            }
        },
        began = { key ->
            makeWay()
            update { it.copy(reading = key, ttsActive = true) }
        },
        playing = { playing ->
            if (playing) makeWay()
            // A live conversation has the sound already; and a voice that waits still wants it back.
            if (!live.active && !engines.held) focus.hold(playing)
            update { it.copy(speaking = playing) }
        },
        ended = { failure ->
            engines.quiet(); focus.hold(false)
            if (!live.active) engines.hold(VoiceHold.OtherSound, false)
            update { it.copy(speaking = false, ttsActive = false, reading = null) }
            failure?.let { words -> scope.launch { stateHolder.tell(VoiceNotices.notReadAloud(words)) } }
        },
    )

    private val voice: VoiceState get() = stateHolder.current.voice
    private val live: LiveVoiceCoordinator = LiveVoiceCoordinator(
        app, stateHolder, scope, providers, http = { engines.http },
        openAiAssistantKey = { stateHolder.current.assistant.settings.providers.firstOrNull { it.kind == AssistantProviderKind.OpenAI && it.hasKey }?.let { assistantKey(it.id) } },
        refusal = ::refusal,
        listening = LiveListening(start = { lead -> startListening(VoiceFrom.Live, provider = null, interrupt = false, lead) }, stop = ::stopListening),
        assistant = assistantBridge,
        speech = object : LiveSpeech {
            override val rms get() = engines.outputRms
            override fun setVolume(gain: Float) = engines.setVolume(gain)
            override fun hold(on: Boolean) = engines.hold(VoiceHold.Listening, on)
            override fun pause(on: Boolean) = engines.hold(VoiceHold.OtherSound, on)
            override suspend fun hush(turn: Boolean) {
                if (turn) reader.quiet()
                sessions.hushAndWait()
            }
        },
        microphone = { capture.frames() },
        onLevel = { _level.value = it },
    )

    fun start() {
        providers.start()
        scope.launch {
            forgetModels()
            local.start()
            update { it.copy(spoken = SpokenReplies.of(preferences.getString(REPLIES, null)), microphone = microphone()) }
        }
        scope.launch {
            var before = stateHolder.current.assistant
            combine(
                stateHolder.snapshot.distinctUntilChanged { old, new -> old.assistant == new.assistant && old.mcp.question == new.mcp.question && old.codingAgents.pendingActions == new.codingAgents.pendingActions },
                stateHolder.assistantLive,
            ) { now, liveState ->
                val assistant = now.assistant
                val live = liveState.forChat(assistant.workspace, assistant.session)
                val turn = assistant.turn
                (if (turn != null && live != null) assistant.copy(turn = turn.copy(live = live)) else assistant) to Asked.of(now)
            }.collect { (after, question) ->
                reader.next(before, after, if (voice.live.active) SpokenReplies.InBubble else voice.spoken, question).forEach(::cue)
                before = after
            }
        }
        scope.launch { PhoneForegroundService.microphone.collect { away -> update { it.copy(away = away) } } }
    }

    fun handle(intent: VoiceIntent) {
        when (intent) {
            VoiceIntent.Refresh -> update { it.copy(microphone = microphone()) }
            is LiveVoiceIntent -> live.handle(intent)
            is LocalModelIntent -> local.handle(intent)
            is VoiceIntent.Listen -> startListening(intent.from, provider = null, interrupt = intent.interrupt)
            VoiceIntent.FinishListening -> hearings.finish()
            VoiceIntent.CancelListening -> stopListening()
            is SpeechIntent.Test -> startListening(VoiceFrom.Test, provider = intent.id, interrupt = true)
            is SpeechIntent.Hear -> sample(intent.id)
            is SpeechIntent.Choices -> choices(intent.id)
            is SpeechIntent -> providers.handle(intent)
            VoiceIntent.Silence -> if (live.active) live.handle(LiveVoiceIntent.Interrupt) else { cutIn(); silence() }
            VoiceIntent.Sample -> sample(provider = null)
            is VoiceIntent.Read -> read(intent.key, intent.text)
            is VoiceIntent.ChooseSpokenReplies -> choose(intent.spoken)
        }
    }

    /** Refuses mic away from iCode unless phone control's foreground service holds it. */
    private suspend fun refusal(): String? {
        if (!microphone()) return "Microphone access is needed"
        if (iCodeOnScreen.value || voice.away) return null
        if (stateHolder.current.phone.overApps) {
            PhoneForegroundService.start(app, microphone = true)
            withTimeoutOrNull(MIC_WAIT_MILLIS) { PhoneForegroundService.microphone.first { it } }
        }
        return "Open iCode once to use the microphone".takeUnless { iCodeOnScreen.value || voice.away }
    }

    /** Current spoken-replies setting, read by both Voice UI and assistant tools. */
    fun spokenReplies(): SpokenReplies = voice.spoken

    /** Updates spoken-replies mode (Off / Spoken / Always); shared by UI and assistant tools. */
    fun setSpokenReplies(spoken: SpokenReplies) = choose(spoken)

    /** Queries [id]'s remote speech API for available voices and models; shared by UI and tools. */
    suspend fun fetchChoices(id: String): VoiceChoices =
        providers.connection(id, SpeechWay.Speaking).map { (provider, key) ->
            try {
                engines.choicesOf(provider, key)
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (failed: Exception) {
                VoiceChoices(problem = failed.words(provider, SpeechWay.Speaking))
            }
        }.getOrElse { VoiceChoices(problem = it.message) }

    /** What [id]'s API lists for its page, asked again; a failure is kept for the page, in its words. */
    private fun choices(id: String) {
        update { it.copy(choices = it.choices - id) }
        scope.launch {
            val listed = fetchChoices(id)
            update { it.copy(choices = it.choices + (id to listed)) }
        }
    }

    /**
     * Enforces mutual exclusion between TTS playback and STT listening (#68): non-interrupting
     * requests (panel open / Talk resume) are ignored while TTS is active; explicit interrupts await
     * full audio teardown plus a short acoustic settle before opening the microphone.
     */
    private fun startListening(from: VoiceFrom, provider: String?, interrupt: Boolean, lead: Boolean = false) {
        val playbackActive = (sessions.active || voice.playbackActive) && !engines.held
        if (!interrupt && playbackActive) return
        listenRequest?.cancel()
        listenRequest = null
        if (!playbackActive) return hearings.listen(from, provider, lead)
        cutIn()
        reader.quiet()
        listenRequest = scope.launch {
            val wasActive = sessions.hushAndWait()
            if (wasActive) delay(ACOUSTIC_TAIL_MILLIS)
            if (!sessions.active && !voice.playbackActive) hearings.listen(from, provider)
        }
    }

    private fun stopListening() { listenRequest?.cancel(); listenRequest = null; hearings.stop() }

    /** The voice is to speak: nothing listens meanwhile, unless the voice itself waits for what is heard. */
    private fun makeWay() { if (!engines.held) stopListening() }

    /** The user stops it while it talks. */
    private fun cutIn() = update { if (it.speaking) it.copy(cutIns = it.cutIns + 1) else it }

    /** Silence, for the rest of the turn being read too. */
    private fun silence() { reader.quiet(); sessions.hush() }

    /** The sample, said by [provider] — null: the one that speaks. */
    private fun sample(provider: String?) { stopListening(); sessions.begin(provider = provider); sessions.say(SAMPLE); sessions.end() }

    /** An answer read on request, as Spoken replies would say it, whatever they are set to: the user asked. */
    private fun read(key: String, text: String) {
        val sentences = SpokenText.ready(text, final = true).sentences
        if (sentences.isEmpty()) return
        stopListening(); sessions.begin(reading = key); sentences.forEach(sessions::say); sessions.end()
    }

    private fun cue(cue: VoiceCue) = when (cue) {
        VoiceCue.Begin -> { makeWay(); sessions.begin() }
        is VoiceCue.Say -> { makeWay(); sessions.say(cue.text) }
        VoiceCue.End -> sessions.end()
        VoiceCue.Hush -> sessions.hush()
    }

    private fun choose(spoken: SpokenReplies) {
        preferences.edit { putString(REPLIES, spoken.name) }
        if (spoken == SpokenReplies.Off) sessions.hush()
        update { it.copy(spoken = spoken) }
    }

    private fun forgetModels() {
        File(app.noBackupFilesDir, OLD_MODELS).takeIf { it.exists() }?.deleteRecursively()
        if (OLD_KEYS.any(preferences::contains)) preferences.edit { OLD_KEYS.forEach(::remove) }
    }

    private fun assistantKey(id: String): String? = assistantKeys.connection(id)?.takeIf { it.kind == AssistantProviderKind.OpenAI }?.apiKey

    private fun microphone() = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun update(change: (VoiceState) -> VoiceState) = stateHolder.update { it.copy(voice = change(it.voice)) }

    private companion object {
        const val PREFERENCES = "voice"
        const val REPLIES = "replies"
        const val OLD_MODELS = "voice"
        val OLD_KEYS = listOf("listening", "listenModel", "speaking", "voice")
        const val SAMPLE = "Hello! This is how I read my answers aloud."
        const val MIC_WAIT_MILLIS = 1_500L
        /** Lets residual speaker output fade before opening the microphone after an explicit interrupt (#68). */
        const val ACOUSTIC_TAIL_MILLIS = 160L
    }
}
