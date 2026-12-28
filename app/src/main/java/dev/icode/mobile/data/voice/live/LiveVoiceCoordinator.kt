package dev.icode.mobile.data.voice.live

import android.content.Context
import dev.icode.mobile.data.voice.speech.SpeechProviders
import dev.icode.mobile.data.voice.speech.VoiceFocus
import dev.icode.mobile.data.voice.speech.VoicePlayer
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.LiveVoiceIntent
import dev.icode.mobile.domain.voice.LiveAudioRoute
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceState
import dev.icode.mobile.domain.voice.LiveVoiceTransport
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceMetrics
import dev.icode.mobile.domain.voice.VoiceRules
import dev.icode.mobile.domain.voice.VoiceTurnSample
import io.ktor.client.HttpClient
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Process-scoped owner of first-class real-time voice conversations (Issue #67, #80).
 *
 * Coordinates [LiveAudioRouter] (`MODE_IN_COMMUNICATION` + BT/Wired/Speaker routing + noisy guard),
 * [VoiceFocus] with focus-loss interruption, mutual exclusion with one-shot STT/TTS (#68),
 * transport selection ([LiveVoiceTransport.OpenAiRealtime] vs [LiveVoiceTransport.StreamingPipeline]),
 * mid-sentence barge-in, mute, metrics collection, and live transcript sync into chat.
 */
internal class LiveVoiceCoordinator(
    private val context: Context,
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
    private val providers: SpeechProviders,
    private val http: () -> HttpClient,
    private val openAiAssistantKey: () -> String?,
    private val refusal: suspend () -> String?,
    private val stopOneShotListening: () -> Unit,
    private val hushSpeechAndWait: suspend () -> Boolean,
    private val startPipelineHearing: (VoiceFrom) -> Unit,
    private val sendAssistantMessage: (String) -> Unit,
    private val stopAssistant: () -> Unit,
    private val recordVoiceExchange: (userText: String, assistantText: String) -> Unit,
    private val onLevel: (Float) -> Unit,
    private val setPlaybackVolume: (Float) -> Unit = {},
    private val playbackLevel: () -> Float = { 0f },
    private val fullDuplexFactory: () -> FullDuplexAudioSession = { FullDuplexAudioSession(context, muted = { false }, onLevel = onLevel) },
) {
    val metrics = VoiceMetrics()
    private val focus = VoiceFocus(context, communication = true) { _, mayDuck ->
        if (!mayDuck) interrupt()
    }
    private val router = LiveAudioRouter(
        context = context,
        onRouteChanged = { route -> update { it.copy(audioRoute = route) } },
        onBecomingNoisy = { interrupt() },
    )
    private val lock = Any()
    private var job: Job? = null
    private var activeTransport: LiveTransport? = null
    @Volatile private var muted = false

    val active: Boolean get() = stateHolder.current.voice.live.active
    val isMuted: Boolean get() = muted

    fun handle(intent: LiveVoiceIntent) {
        when (intent) {
            is LiveVoiceIntent.Start -> start(intent.from, intent.transport)
            LiveVoiceIntent.Stop -> stop()
            LiveVoiceIntent.ToggleMute -> toggleMute()
            LiveVoiceIntent.Interrupt -> interrupt()
        }
    }

    fun start(from: VoiceFrom, requested: LiveVoiceTransport? = null) {
        synchronized(lock) {
            job?.cancel()
            activeTransport = null
            muted = false
        }
        job = scope.launch {
            update { LiveVoiceState(phase = LiveVoicePhase.Connecting, from = from) }
            val problem = refusal()
            if (problem != null) {
                update { LiveVoiceState(phase = LiveVoicePhase.Error, from = from, error = problem) }
                return@launch
            }
            stopOneShotListening()
            hushSpeechAndWait()

            val transport = buildTransport(requested)
            synchronized(lock) { activeTransport = transport }
            update { it.copy(transport = transport.kind, error = null) }

            val initialRoute = router.start()
            update { it.copy(audioRoute = initialRoute) }
            focus.hold(true)
            try {
                transport.run(eventsFor(transport.kind))
            } catch (stopped: CancellationException) {
                throw stopped
            } finally {
                synchronized(lock) {
                    if (activeTransport === transport) activeTransport = null
                }
                focus.hold(false)
                router.close()
                onLevel(0f)
                if (stateHolder.current.voice.live.phase != LiveVoicePhase.Error) {
                    update { LiveVoiceState() }
                }
            }
        }
    }

    fun stop() {
        val running = synchronized(lock) {
            activeTransport = null
            muted = false
            job.also { job = null }
        }
        running?.cancel()
        stopOneShotListening()
        scope.launch { hushSpeechAndWait() }
        onLevel(0f)
        update { LiveVoiceState() }
    }

    private fun toggleMute() {
        val transport = synchronized(lock) { activeTransport } ?: return
        val next = !muted
        muted = next
        update { it.copy(muted = next, phase = if (next) LiveVoicePhase.Muted else it.phase) }
        scope.launch { transport.onMuteChanged(next) }
    }

    private fun interrupt() {
        val transport = synchronized(lock) { activeTransport } ?: return
        scope.launch { transport.interrupt() }
    }

    private fun buildTransport(requested: LiveVoiceTransport?): LiveTransport {
        val realtimeConfig = resolveOpenAiRealtime()
        val useRealtime = when (requested) {
            LiveVoiceTransport.OpenAiRealtime -> realtimeConfig != null
            LiveVoiceTransport.StreamingPipeline -> false
            null -> realtimeConfig != null && preferOpenAiRealtime()
        }
        val mic = AndroidLiveMicrophone(muted = { muted }, onLevel = onLevel)
        val fullDuplex = fullDuplexFactory()
        if (useRealtime && realtimeConfig != null) {
            return OpenAiRealtimeSession(
                http = http(),
                apiKey = realtimeConfig.key,
                audio = mic,
                outputFactory = {
                    VoicePlayer(communication = true) { lvl ->
                        if (stateHolder.current.voice.live.phase == LiveVoicePhase.Speaking) onLevel(lvl)
                    }
                },
                model = realtimeConfig.model,
                voice = realtimeConfig.voice,
                speed = realtimeConfig.speed,
                muted = { muted },
            )
        }
        return PipelineLiveSession(
            snapshots = stateHolder.snapshot,
            assistantLive = stateHolder.assistantLive,
            from = VoiceFrom.Live,
            startHearing = { startPipelineHearing(VoiceFrom.Live) },
            stopHearing = stopOneShotListening,
            sendAssistant = sendAssistantMessage,
            stopAssistant = stopAssistant,
            hushSpeechAndWait = hushSpeechAndWait,
            bargeInAudio = mic,
            muted = { muted },
            onLevel = onLevel,
            bargeInFrames = fullDuplex::captureFrames,
            playbackLevel = playbackLevel,
            setPlaybackVolume = setPlaybackVolume,
        )
    }

    /**
     * Auto-picks OpenAI Realtime when an OpenAI speech speaker with key is active and no non-OpenAI
     * LLM provider is selected (preserving full tool/workspace/phone-control turns in StreamingPipeline
     * whenever the user has a workspace/phone-control LLM configured).
     */
    private fun preferOpenAiRealtime(): Boolean {
        val assistant = stateHolder.current.assistant.settings.provider
        val phoneOn = stateHolder.current.phone.service
        if (phoneOn) return false
        return assistant == null || assistant.kind == AssistantProviderKind.OpenAI
    }

    private fun resolveOpenAiRealtime(): RealtimeConfig? {
        val speakerConn = providers.connection(null, SpeechWay.Speaking).getOrNull()
        val speaker = speakerConn?.first?.takeIf { it.kind == SpeechProviderKind.OpenAI }
        val key = speakerConn?.second?.takeIf { speaker != null && it.isNotBlank() }
            ?: openAiAssistantKey()?.takeIf { it.isNotBlank() }
            ?: return null
        val voice = speaker?.let { VoiceRules.voiceUsed(it, Locale.getDefault().toLanguageTag()) }
        val model = speaker?.voiceModelUsed ?: OpenAiRealtimeSession.DEFAULT_MODEL
        return RealtimeConfig(key = key, model = model, voice = voice, speed = speaker?.speed)
    }

    private fun eventsFor(transport: LiveVoiceTransport) = object : LiveTransportEvents {
        override fun onPhase(phase: LiveVoicePhase) = update { it.copy(phase = phase, muted = muted) }
        override fun onAecState(active: Boolean) = update { it.copy(bargeInReady = active) }
        override fun onUserTranscript(text: String, final: Boolean) = update {
            it.copy(userTranscript = text, turnId = if (final && text.isNotBlank()) it.turnId + 1 else it.turnId)
        }
        override fun onAssistantTranscript(text: String, final: Boolean) = update { it.copy(assistantTranscript = text) }
        override fun onAudioRoute(route: LiveAudioRoute) = update { it.copy(audioRoute = route) }
        override fun onMetricsSample(sample: VoiceTurnSample) = metrics.record(sample)
        override fun onTurnCompleted(userText: String, assistantText: String) {
            update { it.copy(turns = it.turns + 1) }
            if (transport == LiveVoiceTransport.OpenAiRealtime && (userText.isNotBlank() || assistantText.isNotBlank())) {
                recordVoiceExchange(userText, assistantText)
            }
        }
        override fun onError(message: String) = update { it.copy(phase = LiveVoicePhase.Error, error = message) }
    }

    private fun update(change: (LiveVoiceState) -> LiveVoiceState) {
        stateHolder.update { it.copy(voice = it.voice.copy(live = change(it.voice.live))) }
    }

    private data class RealtimeConfig(val key: String, val model: String, val voice: String?, val speed: Float?)
}
