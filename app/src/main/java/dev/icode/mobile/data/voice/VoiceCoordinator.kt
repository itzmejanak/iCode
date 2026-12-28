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
import dev.icode.mobile.data.voice.live.LiveVoiceCoordinator
import dev.icode.mobile.data.voice.local.LocalModelManager
import dev.icode.mobile.data.voice.local.LocalModelStore
import dev.icode.mobile.data.voice.local.LocalSpeechEngine
import dev.icode.mobile.data.voice.local.LocalSpeechRuntime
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

/**
 * Voice in and out (docs/voice-and-phone-control.md), one per process: the microphone for the chat and the
 * bubble, heard by the provider that listens (docs/voice-and-phone-control.md), and the assistant read aloud by the
 * provider that speaks (docs/voice-and-phone-control.md) as Spoken replies says — each sentence as soon as it is
 * written ([SpokenTurn]), from one speech session per turn. What is heard and said is never logged; a
 * failure logs its type only.
 */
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
    @Volatile private var activeOutput: VoiceOutput? = null
    private var listenRequest: Job? = null
    val localModelStore: LocalModelStore by lazy { LocalModelStore(app) }
    val localRuntime: LocalSpeechRuntime by lazy { LocalSpeechRuntime(localModelStore) }
    private val localModels: LocalModelManager by lazy { LocalModelManager(localModelStore, localRuntime, stateHolder, scope) }
    private val fullDuplex: FullDuplexAudioSession by lazy { FullDuplexAudioSession(app, detectorFactory = localRuntime::openVad, muted = { live.isMuted }, onLevel = { _level.value = it }) }
    private val engines: SpeechEngines = SpeechEngines(
        app, scope,
        onLevel = { _level.value = it },
        onOutputLevel = { lvl -> if (voice.speaking || voice.live.phase == LiveVoicePhase.Speaking) _level.value = lvl },
        onOutputCreated = { activeOutput = it },
        localSpeech = { LocalSpeechEngine(localModelStore, localRuntime, frameSource = fullDuplex::captureFrames, preRollSupplier = fullDuplex::snapshotPreRoll) },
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
        blocked = { sessions.active },
    )

    private val focus = VoiceFocus(app) { _, mayDuck -> if (!mayDuck) sessions.hush() }
    private val sessions: VoiceSessions = VoiceSessions(
        scope,
        use = { id ->
            providers.connection(id, SpeechWay.Speaking).mapCatching { (provider, key) ->
                val voice = VoiceRules.voiceUsed(provider, Locale.getDefault().toLanguageTag())
                val comm = live.active
                val request = VoiceRequest(voice, provider.voiceModelUsed, provider.language, provider.speed, communication = comm)
                VoiceUse(provider, engines.voiceOf(provider, key, communication = comm), request)
            }
        },
        began = { key ->
            stopListening()
            update { it.copy(reading = key, ttsActive = true) }
        },
        playing = { playing ->
            if (playing) stopListening()
            focus.hold(playing)
            update { it.copy(speaking = playing) }
        },
        ended = { failure ->
            activeOutput = null; focus.hold(false)
            update { it.copy(speaking = false, ttsActive = false, reading = null) }
            failure?.let { words -> scope.launch { stateHolder.tell(VoiceNotices.notReadAloud(words)) } }
        },
    )

    val liveMetrics: VoiceMetrics get() = live.metrics
    private val voice: VoiceState get() = stateHolder.current.voice
    private val live = LiveVoiceCoordinator(
        app, stateHolder, scope, providers, http = { engines.http },
        openAiAssistantKey = { stateHolder.current.assistant.settings.providers.firstOrNull { it.kind == AssistantProviderKind.OpenAI && it.hasKey }?.let { assistantKey(it.id) } },
        refusal = ::refusal, stopOneShotListening = ::stopListening, hushSpeechAndWait = sessions::hushAndWait,
        startPipelineHearing = { from -> startListening(from, provider = null, interrupt = false) },
        sendAssistantMessage = { text -> assistantBridge.send(text) },
        stopAssistant = { assistantBridge.stop() },
        recordVoiceExchange = { u, a -> assistantBridge.recordExchange(u, a) },
        onLevel = { _level.value = it },
        setPlaybackVolume = { gain -> activeOutput?.setVolume(gain) },
        playbackLevel = { activeOutput?.currentRms ?: 0f },
        fullDuplexFactory = { fullDuplex },
    )

    fun start() {
        providers.start()
        scope.launch {
            forgetModels()
            localModels.refresh()
            update { it.copy(spoken = SpokenReplies.of(preferences.getString(REPLIES, null)), microphone = microphone()) }
        }
        scope.launch {
            var before = stateHolder.current.assistant
            combine(
                stateHolder.snapshot.map { it.assistant }.distinctUntilChanged(),
                stateHolder.assistantLive,
            ) { assistant, liveState ->
                val live = liveState.forChat(assistant.workspace, assistant.session)
                val turn = assistant.turn
                if (turn != null && live != null) assistant.copy(turn = turn.copy(live = live)) else assistant
            }.collect { after ->
                reader.next(before, after, if (voice.live.active) SpokenReplies.InBubble else voice.spoken).forEach(::cue)
                before = after
            }
        }
        scope.launch { PhoneForegroundService.microphone.collect { away -> update { it.copy(away = away) } } }
    }

    fun handle(intent: VoiceIntent) {
        when (intent) {
            VoiceIntent.Refresh -> update { it.copy(microphone = microphone()) }
            is LiveVoiceIntent -> live.handle(intent)
            is LocalModelIntent -> localModels.handle(intent)
            is VoiceIntent.Listen -> startListening(intent.from, provider = null, interrupt = intent.interrupt)
            VoiceIntent.FinishListening -> hearings.finish()
            VoiceIntent.CancelListening -> stopListening()
            is SpeechIntent.Test -> startListening(VoiceFrom.Test, provider = intent.id, interrupt = true)
            is SpeechIntent.Hear -> sample(intent.id)
            is SpeechIntent.Choices -> choices(intent.id)
            is SpeechIntent -> providers.handle(intent)
            VoiceIntent.Silence -> if (live.active) live.handle(LiveVoiceIntent.Interrupt) else sessions.hush()
            VoiceIntent.Sample -> sample(provider = null)
            is VoiceIntent.Read -> read(intent.key, intent.text)
            is VoiceIntent.ChooseSpokenReplies -> choose(intent.spoken)
        }
    }

    /**
     * Why the microphone cannot listen now, or null. Away from iCode, Android lets an app take it only
     * through a foreground service that already holds it: the bubble asks phone control's service to
     * take it first.
     */
    private suspend fun refusal(): String? {
        if (!microphone()) return "Microphone access is needed"
        if (iCodeOnScreen.value || voice.away) return null
        if (stateHolder.current.phone.bubble) {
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
    private fun startListening(from: VoiceFrom, provider: String?, interrupt: Boolean) {
        val playbackActive = sessions.active || voice.playbackActive
        if (!interrupt && playbackActive) return
        listenRequest?.cancel()
        listenRequest = null
        if (!playbackActive) {
            hearings.listen(from, provider)
            return
        }
        listenRequest = scope.launch {
            val wasActive = sessions.hushAndWait()
            if (wasActive) delay(ACOUSTIC_TAIL_MILLIS)
            if (!sessions.active && !voice.playbackActive) hearings.listen(from, provider)
        }
    }

    private fun stopListening() { listenRequest?.cancel(); listenRequest = null; hearings.stop() }

    /** The sample, said by [provider] — null: the one that speaks. */
    private fun sample(provider: String?) { stopListening(); sessions.begin(provider = provider); sessions.say(SAMPLE); sessions.end() }

    /** An answer read on request, as Spoken replies would say it, whatever they are set to: the user asked. */
    private fun read(key: String, text: String) {
        val sentences = SpokenText.ready(text, final = true).sentences
        if (sentences.isEmpty()) return
        stopListening(); sessions.begin(reading = key); sentences.forEach(sessions::say); sessions.end()
    }

    private fun cue(cue: VoiceCue) = when (cue) {
        VoiceCue.Begin -> { stopListening(); sessions.begin() }
        is VoiceCue.Say -> { stopListening(); sessions.say(cue.text) }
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
