package dev.icode.mobile.data.voice.speech

import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.domain.voice.SpeechProvider
import dev.icode.mobile.domain.voice.SpeechTrouble
import dev.icode.mobile.domain.voice.SpeechWay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.launch

/** The provider a speech session uses, its engine, and what it is asked. */
internal class VoiceUse(val provider: SpeechProvider, val engine: VoiceEngine, val request: VoiceRequest)

/** A sample of [provider]'s voice: the one it reads with, or [voice], one of its own. */
internal data class VoiceSample(val provider: String, val voice: String? = null)

/**
 * One speech session at a time (docs/voice-and-phone-control.md), whichever engine says it: a turn's sentences, the
 * chat's ▶, or Play Sample. A session that begins stops the one before it; its engine gets ready at
 * once — while the model still thinks — and says each sentence in turn until the session ends. What is
 * said is never logged; a failure logs its type only.
 */
internal class VoiceSessions(
    private val scope: CoroutineScope,
    /** What is to be heard — null: the one that speaks — with its engine; or why there is none (its key missing, for one). */
    private val use: (sample: VoiceSample?) -> Result<VoiceUse>,
    /** A session began; [reading] is the answer it reads on request, by its key. */
    private val began: (reading: String?) -> Unit,
    /** Whether the session sounds now. */
    private val playing: (Boolean) -> Unit,
    /** The session ended: why it said nothing more, in the provider's words; or, null, it said it all, or was hushed. */
    private val ended: (failure: String?) -> Unit,
    /** This provider spoke, or, with the trouble, could not. */
    private val served: (SpeechProvider, SpeechTrouble?) -> Unit = { _, _ -> },
) {
    private val lock = Any()
    private var sentences: Channel<String>? = null
    private var job: Job? = null
    private var session = 0L
    private var activeSession = false
    private var engineStarted = false

    /** True from [begin] until the session ends or is hushed (covers engine startup and inter-sentence gaps, #68). */
    val active: Boolean get() = synchronized(lock) { activeSession }

    /** A new session, of the one that speaks or a [sample]; [reading]: the answer it reads on request, by its key. */
    fun begin(reading: String? = null, sample: VoiceSample? = null) {
        synchronized(lock) { beginLocked(reading, sample) }
    }

    /** Says [text] in this session, or in a new one. */
    fun say(text: String) {
        synchronized(lock) { (sentences ?: beginLocked(null, null)).trySend(text) }
    }

    /** Nothing more is said: the session ends once what it has is said. */
    fun end() {
        synchronized(lock) {
            sentences?.close()
            sentences = null
        }
    }

    /** Silence, at once. */
    fun hush() {
        synchronized(lock) { hushLocked() }
    }

    /**
     * Stops any active speech session and waits until its engine has released audio output (#68).
     * Returns true when a session was active or still shutting down.
     */
    suspend fun hushAndWait(): Boolean {
        val running = synchronized(lock) {
            val current = job
            val wasActive = activeSession || current?.isActive == true
            hushLocked()
            if (wasActive) current else null
        }
        running?.cancelAndJoin()
        return running != null
    }

    private fun beginLocked(reading: String?, sample: VoiceSample?): Channel<String> {
        val previous = job
        hushLocked()
        val queue = Channel<String>(Channel.UNLIMITED)
        val id = ++session
        sentences = queue
        activeSession = true
        engineStarted = false
        began(reading)
        job = scope.launch {
            synchronized(lock) { if (session == id) engineStarted = true }
            previous?.cancelAndJoin()
            var failure: String? = null
            try {
                failure = speak(id, sample, queue)
            } finally {
                synchronized(lock) {
                    if (session == id) {
                        activeSession = false
                        engineStarted = false
                        ended(failure)
                    }
                }
            }
        }
        return queue
    }

    /** Session [id] says [queue]: why it failed, in the provider's words; or null. */
    private suspend fun speak(id: Long, sample: VoiceSample?, queue: ReceiveChannel<String>): String? {
        val chosen = use(sample).getOrElse { return it.message }
        return try {
            chosen.engine.speak(queue, chosen.request) { sounds ->
                synchronized(lock) { if (session == id) playing(sounds) }
                if (sounds) served(chosen.provider, null)
            }
            null
        } catch (stopped: CancellationException) {
            throw stopped
        } catch (failed: Exception) {
            BackendLog.w(TAG, "Speaking failed (${failed.javaClass.simpleName})")
            failed.trouble(chosen.provider, SpeechWay.Speaking).also { served(chosen.provider, it) }.words
        }
    }

    private fun hushLocked() {
        val wasActive = activeSession
        val needsImmediateEnd = wasActive && !engineStarted
        if (needsImmediateEnd) session++
        activeSession = false
        sentences?.close()
        sentences = null
        job?.cancel()
        if (needsImmediateEnd) {
            engineStarted = false
            ended(null)
        }
    }

    private companion object {
        const val TAG = "Voice"
    }
}
