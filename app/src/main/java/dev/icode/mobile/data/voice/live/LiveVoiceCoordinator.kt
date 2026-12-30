package dev.icode.mobile.data.voice.live

import android.content.Context
import dev.icode.mobile.data.voice.speech.SpeechProviders
import dev.icode.mobile.data.voice.speech.VoiceFocus
import dev.icode.mobile.data.voice.speech.VoicePlayer
import dev.icode.mobile.data.workspace.ICodeStateHolder
import dev.icode.mobile.domain.AssistantProviderKind
import dev.icode.mobile.domain.LiveVoiceIntent
import dev.icode.mobile.domain.voice.LiveTranscript
import dev.icode.mobile.domain.voice.LiveVoicePhase
import dev.icode.mobile.domain.voice.LiveVoiceState
import dev.icode.mobile.domain.voice.LiveVoiceTransport
import dev.icode.mobile.domain.voice.SpeechProviderKind
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceRules
import io.ktor.client.HttpClient
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Owns the live conversation, one at a time (#67, #80): which [LiveTransport] it runs on, the sound's
 * route and focus while it lasts, mute, and what the screens show of it. Another app that takes the
 * sound, or headphones pulled out, quiet the voice; the assistant's work goes on.
 */
internal class LiveVoiceCoordinator(
    private val context: Context,
    private val stateHolder: ICodeStateHolder,
    private val scope: CoroutineScope,
    private val providers: SpeechProviders,
    private val http: () -> HttpClient,
    private val openAiAssistantKey: () -> String?,
    private val refusal: suspend () -> String?,
    private val listening: LiveListening,
    private val assistant: LiveAssistantBridge,
    private val speech: LiveSpeech,
    private val microphone: () -> Flow<LiveAudioFrame>,
    private val onLevel: (Float) -> Unit,
) {
    private val focus = VoiceFocus(context, communication = true, pause = { on -> current()?.pause(on) }, lost = ::quiet)
    private val router = LiveAudioRouter(context, onBecomingNoisy = ::quiet)
    private val lock = Any()
    private var job: Job? = null
    private var activeTransport: LiveTransport? = null

    @Volatile var isMuted = false
        private set

    val active: Boolean get() = stateHolder.current.voice.live.active

    fun handle(intent: LiveVoiceIntent) {
        when (intent) {
            is LiveVoiceIntent.Start -> start(intent.from, intent.transport)
            LiveVoiceIntent.Stop -> stop()
            LiveVoiceIntent.ToggleMute -> toggleMute()
            LiveVoiceIntent.Interrupt -> current()?.interrupt()
        }
    }

    private fun start(from: VoiceFrom, requested: LiveVoiceTransport?) {
        synchronized(lock) {
            job?.cancel()
            activeTransport = null
            isMuted = false
            job = scope.launch { converse(from, requested) }
        }
    }

    private suspend fun converse(from: VoiceFrom, requested: LiveVoiceTransport?) {
        update { LiveVoiceState(phase = LiveVoicePhase.Connecting, from = from) }
        stateHolder.updateLiveTranscript { LiveTranscript() }
        refusal()?.let { problem ->
            update { LiveVoiceState(phase = LiveVoicePhase.Error, from = from, error = problem) }
            return
        }
        listening.stop()
        speech.hush(turn = false)

        val transport = transport(requested)
        synchronized(lock) { activeTransport = transport }
        update { it.copy(transport = transport.kind, error = null) }
        router.start()
        focus.hold(true)
        try {
            transport.run(eventsFor(transport.kind))
        } finally {
            synchronized(lock) { if (activeTransport === transport) activeTransport = null }
            focus.hold(false)
            router.close()
            onLevel(0f)
            if (stateHolder.current.voice.live.phase != LiveVoicePhase.Error) update { LiveVoiceState() }
        }
    }

    private fun stop() {
        synchronized(lock) {
            activeTransport = null
            isMuted = false
            job.also { job = null }
        }?.cancel()
        listening.stop()
        scope.launch { speech.hush(turn = true) }
        onLevel(0f)
        update { LiveVoiceState() }
    }

    private fun toggleMute() {
        val transport = current() ?: return
        val muted = !isMuted
        isMuted = muted
        update { it.copy(muted = muted, phase = if (muted) LiveVoicePhase.Muted else it.phase) }
        transport.onMuteChanged(muted)
    }

    private fun quiet() {
        val transport = current() ?: return
        scope.launch { transport.quiet() }
    }

    private fun current(): LiveTransport? = synchronized(lock) { activeTransport }

    private fun transport(requested: LiveVoiceTransport?): LiveTransport {
        val realtime = when (requested) {
            LiveVoiceTransport.StreamingPipeline -> null
            LiveVoiceTransport.OpenAiRealtime -> openAiRealtime()
            null -> if (prefersOpenAiRealtime()) openAiRealtime() else null
        }
        return realtime ?: PipelineLiveSession(
            snapshots = stateHolder.snapshot,
            assistantLive = stateHolder.assistantLive,
            listening = listening,
            assistant = assistant,
            speech = speech,
            microphone = microphone,
            muted = { isMuted },
        )
    }

    /** Only where the assistant could not do more by itself: OpenAI's own voice knows no tools, workspace or phone. */
    private fun prefersOpenAiRealtime(): Boolean {
        val assistant = stateHolder.current.assistant.settings.provider
        return !stateHolder.current.phone.service && (assistant == null || assistant.kind == AssistantProviderKind.OpenAI)
    }

    private fun openAiRealtime(): OpenAiRealtimeSession? {
        val chosen = providers.connection(null, SpeechWay.Speaking).getOrNull()?.takeIf { it.first.kind == SpeechProviderKind.OpenAI }
        val speaker = chosen?.first
        val key = chosen?.second?.ifBlank { null } ?: openAiAssistantKey()?.ifBlank { null } ?: return null
        return OpenAiRealtimeSession(
            http = http(),
            apiKey = key,
            audio = AndroidLiveMicrophone(muted = { isMuted }, onLevel = { if (!speaking) onLevel(it) }),
            outputFactory = { VoicePlayer(communication = true) { if (speaking) onLevel(it) } },
            model = speaker?.voiceModelUsed ?: OpenAiRealtimeSession.DEFAULT_MODEL,
            voice = speaker?.let { VoiceRules.voiceUsed(it, Locale.getDefault().toLanguageTag()) },
            speed = speaker?.speed,
            muted = { isMuted },
        )
    }

    private val speaking get() = stateHolder.current.voice.live.phase == LiveVoicePhase.Speaking

    private fun eventsFor(transport: LiveVoiceTransport) = object : LiveTransportEvents {
        override fun onPhase(phase: LiveVoicePhase) {
            // Asked for again where another app took it for good since.
            if (phase == LiveVoicePhase.Speaking) focus.hold(true)
            update { it.copy(phase = phase, muted = isMuted) }
        }

        override fun onAecState(active: Boolean) = update { it.copy(bargeInReady = active) }
        override fun onUserTranscript(text: String) = stateHolder.updateLiveTranscript { it.copy(user = text) }
        override fun onAssistantTranscript(text: String) = stateHolder.updateLiveTranscript { it.copy(assistant = text) }

        /** The assistant's own turns are in the chat already. */
        override fun onTurnCompleted(userText: String, assistantText: String) {
            if (transport != LiveVoiceTransport.OpenAiRealtime || (userText.isBlank() && assistantText.isBlank())) return
            assistant.recordExchange(userText, assistantText)
        }

        override fun onCutIn() = stateHolder.update { it.copy(voice = it.voice.copy(cutIns = it.voice.cutIns + 1)) }

        override fun onError(message: String) = update { it.copy(phase = LiveVoicePhase.Error, error = message) }
    }

    private fun update(change: (LiveVoiceState) -> LiveVoiceState) = stateHolder.update { state ->
        val next = change(state.voice.live)
        if (next == state.voice.live) state else state.copy(voice = state.voice.copy(live = next))
    }
}
