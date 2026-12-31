package dev.icode.mobile.data.voice.live

import android.content.Context
import android.media.AudioManager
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
import dev.icode.mobile.domain.voice.SpeechRules
import dev.icode.mobile.domain.voice.SpeechTrouble
import dev.icode.mobile.domain.voice.SpeechWay
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceRules
import dev.icode.mobile.domain.voice.VoiceTrouble
import dev.icode.mobile.domain.voice.phoneLanguage
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Owns the live conversation, one at a time (#67, #80): which [LiveTransport] it runs on, the sound's
 * route and focus while it lasts, mute, and what the screens show of it. Another app that starts to play
 * ends nothing ([OtherSound]); headphones pulled out quiet the voice; the assistant's work goes on.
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
    private val focus = VoiceFocus(context, communication = true, pause = ::pause, lost = ::accompany)

    /** Over what another app plays, which Android lowers meanwhile. */
    private val over = VoiceFocus(context, pause = ::pause, lost = ::louder)
    private val others: OtherSound = OtherSound { on ->
        over.hold(on)
        if (!on) pause(false)
    }
    private val router = LiveAudioRouter(context, onBecomingNoisy = ::quiet, onCall = ::called)
    private val lock = Any()
    private var job: Job? = null
    private var activeTransport: LiveTransport? = null

    private val muted = MutableStateFlow(false)
    val isMuted: Boolean get() = muted.value

    /** The microphone was closed for a phone call, not by the user. */
    @Volatile private var forCall = false

    /** What goes on, muted or not; and, as far as it is heard, whether the user speaks: by their sound, or by their words. */
    @Volatile private var phase = LiveVoicePhase.Connecting
    @Volatile private var voice = false
    @Volatile private var words = false

    /** [phase] as it shows. The microphone is open all the while, but it listens when the user speaks. */
    private val shown get() = if (phase == LiveVoicePhase.Listening && !voice && !words) LiveVoicePhase.Awaiting else phase

    val active: Boolean get() = stateHolder.current.voice.live.active

    /** Another app plays during the conversation. */
    val besideOthers: Boolean get() = active && others.plays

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
            val before = job
            before?.cancel()
            activeTransport = null
            job = scope.launch {
                // The one before gives the sound and the microphone back first.
                before?.join()
                converse(from, requested)
            }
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
        phase = LiveVoicePhase.Connecting
        voice = false
        words = false

        val transport = transport(requested)
        synchronized(lock) { activeTransport = transport }
        update { it.copy(transport = transport.kind, error = null) }
        router.start()
        // What plays already goes on, as what begins later does; to ask for the sound would pause it.
        if (context.getSystemService(AudioManager::class.java).isMusicActive) others.plays(true) else focus.hold(true)
        try {
            transport.run(eventsFor(transport.kind))
        } finally {
            synchronized(lock) { if (activeTransport === transport) activeTransport = null }
            muted.value = false
            forCall = false
            others.phase(LiveVoicePhase.Idle)
            others.voice(speaks = false)
            others.plays(false)
            focus.hold(false)
            router.close()
            onLevel(0f)
            if (stateHolder.current.voice.live.phase != LiveVoicePhase.Error) update { LiveVoiceState() }
        }
    }

    private fun stop() {
        synchronized(lock) {
            activeTransport = null
            job?.cancel()
            muted.value = false
        }
        listening.stop()
        scope.launch { speech.hush(turn = true) }
        onLevel(0f)
        update { LiveVoiceState() }
    }

    private fun toggleMute() {
        forCall = false
        mute(!isMuted)
    }

    private fun mute(on: Boolean) {
        val transport = current() ?: return
        muted.value = on
        update { it.copy(muted = on, phase = if (on) LiveVoicePhase.Muted else shown) }
        transport.onMuteChanged(on)
    }

    /** The user began to speak, or no longer does. It tells only of a conversation that listens: not of one that is over, muted or failed. */
    private fun hears(voice: Boolean = this.voice, words: Boolean = this.words) {
        synchronized(others) {
            this.voice = voice
            this.words = words
            others.voice(voice)
            if (phase != LiveVoicePhase.Listening) return
            others.phase(shown)
            update { if (it.phase == LiveVoicePhase.Awaiting || it.phase == LiveVoicePhase.Listening) it.copy(phase = shown) else it }
        }
    }

    /** What is said on the phone is not for the assistant: muted until the call is over, unless the user opens the microphone. */
    private fun called(on: Boolean) {
        if (on == forCall || (on && isMuted)) return
        forCall = on
        mute(on)
    }

    private fun pause(on: Boolean) {
        current()?.pause(on)
    }

    /** Another app took the sound for good: it plays on, and iCode listens and talks over it. */
    private fun accompany() {
        pause(false)
        others.plays(true)
    }

    /** What was quieter took the sound anew, as the next video does. */
    private fun louder() {
        pause(false)
        others.louder()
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
            muted = muted,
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
            voice = speaker?.let { VoiceRules.voiceUsed(it, stateHolder.current.voice.languageUsed(phoneLanguage())) },
            speed = speaker?.speed,
            muted = muted,
            failed = { failure, detail ->
                val words = SpeechRules.words(failure, speaker ?: VoiceTrouble.ASSISTANTS, detail, SpeechWay.Speaking)
                speaker?.let { providers.served(it.id, SpeechWay.Speaking, SpeechTrouble(failure, words, SpeechWay.Speaking)) }
                words
            },
        )
    }

    private val speaking get() = stateHolder.current.voice.live.phase == LiveVoicePhase.Speaking

    private fun eventsFor(transport: LiveVoiceTransport) = object : LiveTransportEvents {
        override fun onPhase(phase: LiveVoicePhase) = synchronized(others) {
            this@LiveVoiceCoordinator.phase = phase
            others.phase(shown)
            update { it.copy(phase = if (isMuted && phase != LiveVoicePhase.Error) LiveVoicePhase.Muted else shown, muted = isMuted) }
        }

        override fun onAecState(active: Boolean) = update { it.copy(bargeInReady = active) }
        override fun onVoice(speaks: Boolean) = hears(voice = speaks)
        override fun onUserTranscript(text: String) {
            // OpenAI tells of the voice itself, and writes the words down only later.
            if (transport == LiveVoiceTransport.StreamingPipeline) hears(words = text.isNotBlank())
            stateHolder.updateLiveTranscript { it.copy(user = text) }
        }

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
