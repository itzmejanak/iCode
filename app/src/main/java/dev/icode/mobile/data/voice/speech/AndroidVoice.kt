package dev.icode.mobile.data.voice.speech

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dev.icode.mobile.domain.voice.SpeechFailure
import dev.icode.mobile.domain.voice.SpokenText
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Android's text-to-speech (docs/voice-and-phone-control.md), with the engine and voice the user chose in
 * Android's settings: each sentence queued the moment it comes, so the first is heard while the model
 * still writes the rest. The engine is made when a session begins — while the model still thinks — and
 * let go once none has spoken for a while.
 */
internal class AndroidVoice(context: Context, private val scope: CoroutineScope) : VoiceEngine {
    private val app = context.applicationContext
    private val lock = Any()
    private var engine: Engine? = null
    private var idle: Job? = null
    @Volatile private var queue: Queue? = null
    @Volatile private var held = false

    /** Android's engine with live communication routing, requested pace, and optional BCP-47 language (#80). */
    override suspend fun speak(sentences: ReceiveChannel<String>, request: VoiceRequest, playing: (Boolean) -> Unit) {
        val engine = take()
        try {
            speak(engine, sentences, request, playing)
        } finally {
            letGo()
        }
    }

    private suspend fun speak(engine: Engine, sentences: ReceiveChannel<String>, request: VoiceRequest, playing: (Boolean) -> Unit) {
        if (!engine.ready.await()) throw ProviderFailed(SpeechFailure.Unavailable)
        val queue = Queue(engine.speech, held, playing)
        val speech = engine.speech
        speech.setOnUtteranceProgressListener(queue)
        speech.setAudioAttributes(if (request.communication) VoicePlayer.COMMUNICATION else VoicePlayer.SPEECH)
        speech.setSpeechRate((request.speed ?: 1f).coerceIn(0.5f, 2.0f))
        val language = request.language
        // Told one language, it keeps to it until it is told to go back to its own.
        if (language != null) runCatching { speech.language = Locale.forLanguageTag(language) }
        else if (engine.told) runCatching { speech.voice = speech.defaultVoice }
        engine.told = language != null
        this.queue = queue
        try {
            for (sentence in sentences) SpokenText.parts(sentence, TextToSpeech.getMaxSpeechInputLength() - 1).forEach(queue::say)
            queue.heardOut()
        } catch (stopped: CancellationException) {
            speech.stop()
            playing(false)
            throw stopped
        } finally {
            this.queue = null
            speech.setOnUtteranceProgressListener(null)
        }
        if (queue.failed) throw ProviderFailed(SpeechFailure.Failed)
    }

    /**
     * What Android has been given to say and has not finished. It cannot pause, only stop: held, it
     * stops, and what was not heard whole is said again when it goes on.
     */
    private class Queue(private val speech: TextToSpeech, private var held: Boolean, private val playing: (Boolean) -> Unit) : UtteranceProgressListener() {
        private val waiting = LinkedHashMap<String, String>()
        private val changed = Channel<Unit>(Channel.CONFLATED)
        private var said = 0L
        @Volatile var failed = false
            private set

        @Synchronized
        fun say(part: String) {
            val id = "icode-${++said}"
            waiting[id] = part
            if (!held) give(id, part)
        }

        @Synchronized
        fun hold(on: Boolean) {
            if (held == on) return
            held = on
            if (on) {
                speech.stop()
                playing(false)
            } else {
                // Under new names: the stop above may still be reported, and must not end what is said again.
                val again = waiting.values.toList()
                waiting.clear()
                again.forEach(::say)
            }
        }

        suspend fun heardOut() {
            while (synchronized(this) { waiting.isNotEmpty() }) changed.receive()
        }

        private fun give(id: String, part: String) {
            if (speech.speak(part, TextToSpeech.QUEUE_ADD, null, id) != TextToSpeech.SUCCESS) onError(id, TextToSpeech.ERROR)
        }

        @Synchronized
        private fun over(id: String?) {
            if (waiting.remove(id) != null && waiting.isEmpty()) playing(false)
            changed.trySend(Unit)
        }

        override fun onStart(utteranceId: String?) = playing(true)

        override fun onDone(utteranceId: String?) = over(utteranceId)

        @Deprecated("Android's own, still called before API 21's overload")
        override fun onError(utteranceId: String?) = onError(utteranceId, TextToSpeech.ERROR)

        override fun onError(utteranceId: String?, errorCode: Int) {
            failed = true
            over(utteranceId)
        }

        /** Stopped by a hold it is said again; stopped by anything else it is over. */
        @Synchronized
        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            if (!held) over(utteranceId)
        }
    }

    /** Pauses what is being said, now or next, or goes on with it. */
    fun hold(on: Boolean) {
        held = on
        queue?.hold(on)
    }

    private fun take(): Engine = synchronized(lock) {
        idle?.cancel()
        idle = null
        engine ?: Engine(app).also { engine = it }
    }

    /** No session has spoken for [IDLE_MILLIS]: the engine is let go. Cancelled under the lock, a release never ends a session's engine. */
    private fun letGo() = synchronized(lock) {
        idle = scope.launch {
            delay(IDLE_MILLIS)
            synchronized(lock) {
                if (!isActive) return@synchronized
                engine?.speech?.shutdown()
                engine = null
                idle = null
            }
        }
    }

    /** Android's engine, and whether it started. */
    private class Engine(context: Context) {
        val ready = CompletableDeferred<Boolean>()
        val speech = TextToSpeech(context) { status -> ready.complete(status == TextToSpeech.SUCCESS) }

        /** The last session told it a language. */
        var told = false
    }

    private companion object {
        const val IDLE_MILLIS = 120_000L
    }
}
