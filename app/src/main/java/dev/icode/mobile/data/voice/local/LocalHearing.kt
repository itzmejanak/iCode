package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.log.BackendLog
import dev.icode.mobile.data.voice.live.LiveAudioFrame
import dev.icode.mobile.domain.voice.TurnEndRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/**
 * One utterance heard with an offline recognizer (#80): the whole of it is transcribed again at each
 * pause, and about once a second while the user talks, so by the end nothing is left to transcribe.
 * At a pause Smart Turn hears whether the user sounds done and the transcript says whether it reads
 * done; together they set how much silence ends the turn ([TurnEndRules]). The rules and timings are
 * AlexanderDetkov/droid's (`Voice.kt`, GPL-3.0); on a phone too slow to have the transcript in time,
 * a turn waits for it rather than cutting the user off.
 */
internal class LocalHearing(
    private val backend: LocalAsrBackend,
    private val smartTurn: (FloatArray) -> Float?,
    private val english: Boolean,
    private val onPartial: suspend (String) -> Unit,
) {
    /** What was said up to the speech end at sample [end]. */
    private class Transcript(val end: Int, val text: String)

    private var audio = FloatArray(RATE * 8)
    private var size = 0
    private var speechFrames = 0
    private var firstSpeech = -1
    private var lastSpeech = 0

    /** How loud speech and the rest were, summed over their frames: told in numbers, to see whether a video is taken for the user. */
    private var speechLoudness = 0f
    private var restLoudness = 0f
    private var restFrames = 0

    @Volatile private var transcript: Transcript? = null
    @Volatile private var decodeMillis = 0L
    private var decoding: Job? = null
    private var decodedAt = 0
    private var decodedEnd = -1

    /** Smart Turn's answer for the pause after the speech end at the first number, until it is judged. */
    private var sounds: Pair<Int, Deferred<Float?>>? = null
    private var judgedEnd = -1

    /** The silence that ends the turn, for the pause after the speech end at the first number. */
    private var ending: Pair<Int, Int>? = null

    private val heard get() = speechFrames >= MIN_SPEECH_FRAMES
    private val silence get() = size - lastSpeech
    private val transcribing get() = size < PARTIALS_UP_TO

    /** Listens until the user has finished, or says so with [done]: their words, empty when there were none. */
    suspend fun run(frames: Flow<LiveAudioFrame>, done: Deferred<Unit>): String = coroutineScope {
        launch { runCatching { backend.warmUp() } }
        frames.takeWhile { !done.isCompleted && !over() }.collect { frame ->
            add(frame)
            if (heard && silence >= PAUSE && judgedEnd != lastSpeech) listenToPause()
            transcribeIfDue()
            judge()
        }
        decoding?.join()
        val said = transcript
        val words = when {
            !heard -> ""
            said != null && said.end >= lastSpeech && said.text.isNotEmpty() -> said.text
            else -> backend.transcribe(clip())
        }
        coroutineContext.cancelChildren()
        BackendLog.i(
            "Voice",
            "Hearing: $speechFrames frames of speech at ${speechLoudness / maxOf(speechFrames, 1)}, " +
                "$restFrames without at ${restLoudness / maxOf(restFrames, 1)}, ${words.length} characters",
        )
        words
    }

    private fun add(frame: LiveAudioFrame) {
        val samples = frame.samples
        if (size + samples.size > audio.size) audio = audio.copyOf(maxOf(audio.size * 2, size + samples.size))
        samples.copyInto(audio, size)
        size += samples.size
        if (frame.vadProb < SPEECH_PROBABILITY) {
            restFrames++
            restLoudness += frame.rms
            return
        }
        speechFrames++
        speechLoudness += frame.rms
        if (firstSpeech < 0) firstSpeech = size - samples.size
        lastSpeech = size
    }

    private fun CoroutineScope.listenToPause() {
        judgedEnd = lastSpeech
        val said = audio.copyOfRange(start(), size)
        sounds = lastSpeech to async { runCatching { smartTurn(said) }.getOrNull() }
    }

    /** One pass at a time, of the latest; a live one waits twice as long as the last took, so a long request leaves the cores some rest. */
    private fun CoroutineScope.transcribeIfDue() {
        val pause = silence >= PAUSE
        val spacing = maxOf(RATE.toLong(), decodeMillis * 2 * RATE / 1_000L)
        val periodic = silence < PAUSE / 2 && size - decodedAt >= spacing
        if (!heard || !transcribing || decoding?.isActive == true || decodedEnd == lastSpeech || !(pause || periodic)) return
        val end = lastSpeech
        val clip = clip()
        decodedEnd = end
        decodedAt = size
        decoding = launch {
            val started = System.nanoTime()
            // A pass that failed leaves the final one to say why.
            val text = runCatching { backend.transcribe(clip) }.getOrDefault("")
            decodeMillis = (System.nanoTime() - started) / 1_000_000L
            transcript = Transcript(end, text)
            if (text.isNotEmpty()) onPartial(text)
        }
    }

    /** Judges the pause once Smart Turn has answered and a transcript covers just that speech; more speech since makes it moot. */
    private fun judge() {
        val (end, answer) = sounds ?: return
        if (end != lastSpeech) {
            sounds = null
            return
        }
        val text = transcript?.takeIf { it.end == end }?.text
        if (!answer.isCompleted || (text == null && english && transcribing)) return
        sounds = null
        ending = end to TurnEndRules.judgeSilenceMs(answer.getCompleted(), text, english) * RATE / 1_000
    }

    private fun over(): Boolean = when {
        size >= LONGEST -> true
        !heard -> size >= NOTHING_SAID
        else -> silence >= when {
            ending?.first == lastSpeech -> ending!!.second
            sounds != null -> TurnEndRules.LONG_SILENCE_MS * RATE / 1_000
            else -> TurnEndRules.END_SILENCE_MS * RATE / 1_000
        }
    }

    private fun start() = (firstSpeech - LEAD).coerceAtLeast(0)

    /** What was said, and silence after it, so its end is punctuated as one. */
    private fun clip(): FloatArray = audio.copyOfRange(start(), lastSpeech).copyOf(lastSpeech - start() + SETTLE)

    private companion object {
        const val RATE = TurnEndRules.MIC_SAMPLE_RATE
        const val SPEECH_PROBABILITY = 0.5f

        /** About a quarter of a second of speech before it counts. */
        const val MIN_SPEECH_FRAMES = 8
        const val PAUSE = RATE / 4
        const val LEAD = RATE * 3 / 10
        const val SETTLE = RATE / 2
        const val NOTHING_SAID = RATE * 7
        const val PARTIALS_UP_TO = RATE * 30
        const val LONGEST = RATE * 120
    }
}
