package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.voice.live.LiveAudioFrame
import dev.icode.mobile.data.voice.speech.SpeechEngine
import dev.icode.mobile.data.voice.speech.SpeechEvent
import dev.icode.mobile.data.voice.speech.SpeechRequest
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.SpeechFailure
import dev.icode.mobile.domain.voice.TurnEndRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Fully offline on-device [SpeechEngine] backed by `sherpa-onnx` 2.0.2, Silero VAD v6.2, and
 * Pipecat Smart Turn v3.2 (#80). Supports both low-latency streaming (`StreamingZipformer`) and
 * Droid-style adaptive non-overlapping partials (`ParakeetNeMo`, `SenseVoice`, `Qwen3Asr`),
 * prepending pre-roll audio so barge-in never clips leading words.
 */
internal class LocalSpeechEngine(
    private val store: LocalModelStore,
    private val runtime: LocalSpeechRuntime,
    private val frameSource: () -> Flow<LiveAudioFrame>,
    private val preRollSupplier: () -> FloatArray = { FloatArray(0) },
    private val asrFactory: (LocalModelSpec) -> LocalAsrBackend = runtime::backendFor,
    private val smartTurn: (FloatArray) -> Float? = runtime::smartTurnProbability,
    private val speechProbThreshold: Float = DEFAULT_SPEECH_PROB,
) : SpeechEngine {

    override fun hear(request: SpeechRequest, done: Deferred<Unit>): Flow<SpeechEvent> = channelFlow {
        val spec = resolveModel(request.model)
        if (spec == null) {
            send(SpeechEvent.Failed(SpeechFailure.Unavailable, "Download an on-device speech model in Settings › Assistant › Voice"))
            return@channelFlow
        }
        val backend = try {
            withContext(Dispatchers.IO) { asrFactory(spec) }
        } catch (stopped: CancellationException) {
            throw stopped
        } catch (err: Exception) {
            send(SpeechEvent.Failed(SpeechFailure.Failed, err.message))
            return@channelFlow
        }
        val english = request.language?.startsWith("en", ignoreCase = true) ?: true
        when (backend) {
            is LocalAsrBackend.Streaming -> runStreaming(backend, english, done) { send(it) }
            is LocalAsrBackend.Offline -> runOffline(backend, request.language, english, done) { send(it) }
        }
    }

    private fun resolveModel(requestedId: String?): LocalModelSpec? {
        requestedId?.let(LocalModelCatalog::byId)?.takeIf(store::isInstalled)?.let { return it }
        LocalModelCatalog.byId(store.activeSttId())?.takeIf(store::isInstalled)?.let { return it }
        return LocalModelCatalog.sttModels().firstOrNull(store::isInstalled)
    }

    private suspend fun runStreaming(
        backend: LocalAsrBackend.Streaming,
        english: Boolean,
        done: Deferred<Unit>,
        emit: suspend (SpeechEvent) -> Unit,
    ) = withContext(Dispatchers.Default) {
        val stream = backend.openStream()
        val tracker = UtteranceTracker(english, smartTurn, speechProbThreshold)
        val stopFlag = DoneFlag(this, done)
        var lastPartial = ""
        try {
            val lead = preRollSupplier().takeLastSamples(MAX_PRE_ROLL_SAMPLES)
            if (lead.isNotEmpty()) {
                tracker.appendSamples(lead)
                stream.accept(lead)
            }
            frameSource().takeWhile { !stopFlag.done && !tracker.shouldStop }.collect { frame ->
                tracker.onFrame(frame)
                stream.accept(frame.samples)
                val text = stream.decodeReady()
                if (text.isNotEmpty() && text != lastPartial) {
                    lastPartial = text
                    tracker.updateTranscript(text, tracker.lastSpeechEnd)
                    emit(SpeechEvent.Words(text, final = false))
                }
                tracker.maybeEvaluatePause(this)
            }
            if (!tracker.heardSpeech) {
                emit(SpeechEvent.Words("", final = true))
                return@withContext
            }
            val finalText = stream.finish().ifBlank { lastPartial }
            val cleaned = if (english && TurnEndRules.fillerOnly(finalText)) "" else finalText
            emit(SpeechEvent.Words(cleaned, final = true))
        } finally {
            stopFlag.cancel()
            tracker.cancelPending()
            stream.close()
        }
    }

    private suspend fun runOffline(
        backend: LocalAsrBackend.Offline,
        language: String?,
        english: Boolean,
        done: Deferred<Unit>,
        emit: suspend (SpeechEvent) -> Unit,
    ) = withContext(Dispatchers.Default) {
        val tracker = UtteranceTracker(english, smartTurn, speechProbThreshold)
        val stopFlag = DoneFlag(this, done)
        var decodeJob: Job? = null
        var lastPartialSample = 0
        var lastDecodeMs = 0L
        var lastDecodedEnd = -1
        var lastPartial = ""
        try {
            val lead = preRollSupplier().takeLastSamples(MAX_PRE_ROLL_SAMPLES)
            if (lead.isNotEmpty()) tracker.appendSamples(lead)

            frameSource().takeWhile { !stopFlag.done && !tracker.shouldStop }.collect { frame ->
                tracker.onFrame(frame)
                val silence = tracker.silenceSamples
                val isPause = tracker.heardSpeech && silence >= PAUSE_SAMPLES
                val spacing = maxOf(PARTIAL_MIN_INTERVAL_SAMPLES, (lastDecodeMs * 2 * RATE / 1000L).toInt())
                val periodic = tracker.heardSpeech && silence < PAUSE_SAMPLES / 2 && (tracker.totalSamples - lastPartialSample) >= spacing

                if ((isPause || periodic) && decodeJob?.isActive != true && lastDecodedEnd != tracker.lastSpeechEnd) {
                    val spokeEnd = tracker.lastSpeechEnd
                    val clip = tracker.clipWithSettle()
                    lastPartialSample = tracker.totalSamples
                    decodeJob = launch(Dispatchers.Default) {
                        val t0 = System.nanoTime()
                        val text = runCatching { backend.transcribe(clip, language) }.getOrDefault("")
                        lastDecodeMs = (System.nanoTime() - t0) / 1_000_000L
                        lastDecodedEnd = spokeEnd
                        if (text.isNotEmpty()) {
                            lastPartial = text
                            tracker.updateTranscript(text, spokeEnd)
                            emit(SpeechEvent.Words(text, final = false))
                        }
                    }
                }
                tracker.maybeEvaluatePause(this)
            }
            decodeJob?.join()
            if (!tracker.heardSpeech) {
                emit(SpeechEvent.Words("", final = true))
                return@withContext
            }
            val finalText = if (lastDecodedEnd >= tracker.lastSpeechEnd && lastPartial.isNotEmpty()) {
                lastPartial
            } else {
                backend.transcribe(tracker.clipWithSettle(), language)
            }
            val cleaned = if (english && TurnEndRules.fillerOnly(finalText)) "" else finalText
            emit(SpeechEvent.Words(cleaned, final = true))
        } finally {
            stopFlag.cancel()
            decodeJob?.cancel()
            tracker.cancelPending()
        }
    }

    private class DoneFlag(scope: CoroutineScope, done: Deferred<Unit>) {
        @Volatile var done: Boolean = false
        private val job = scope.launch { done.await(); this@DoneFlag.done = true }
        fun cancel() = job.cancel()
    }

    private class UtteranceTracker(
        private val english: Boolean,
        private val smartTurn: (FloatArray) -> Float?,
        private val threshold: Float,
    ) {
        private var data = FloatArray(RATE * 8)
        var totalSamples = 0
            private set
        private var speechFrames = 0
        private var firstSpeech = -1
        var lastSpeechEnd = 0
            private set
        private var judgedEnd = -1
        private var endingMs = TurnEndRules.END_SILENCE_MS
        private var transcript: String? = null
        private var transcriptEnd = -1
        private var turnJob: Job? = null

        val heardSpeech: Boolean get() = speechFrames >= MIN_SPEECH_FRAMES
        val silenceSamples: Int get() = (totalSamples - lastSpeechEnd).coerceAtLeast(0)
        val shouldStop: Boolean
            get() = when {
                totalSamples >= MAX_UTTERANCE_SAMPLES -> true
                !heardSpeech && totalSamples >= NO_SPEECH_SAMPLES -> true
                heardSpeech && silenceSamples >= endingMs * RATE / 1000 -> true
                else -> false
            }

        fun appendSamples(samples: FloatArray) {
            if (totalSamples + samples.size > data.size) {
                data = data.copyOf(maxOf(data.size * 2, totalSamples + samples.size))
            }
            samples.copyInto(data, totalSamples)
            totalSamples += samples.size
        }

        fun onFrame(frame: LiveAudioFrame) {
            appendSamples(frame.samples)
            if (frame.vadProb >= threshold) {
                speechFrames++
                if (firstSpeech < 0) firstSpeech = (totalSamples - frame.samples.size).coerceAtLeast(0)
                lastSpeechEnd = totalSamples
                endingMs = TurnEndRules.END_SILENCE_MS
            }
        }

        fun updateTranscript(text: String, spokeEnd: Int) {
            transcript = text
            transcriptEnd = spokeEnd
        }

        fun maybeEvaluatePause(scope: CoroutineScope) {
            if (!heardSpeech || silenceSamples < PAUSE_SAMPLES || judgedEnd == lastSpeechEnd) return
            val spokeEnd = lastSpeechEnd
            judgedEnd = spokeEnd
            val sliceStart = (firstSpeech - LEAD_SAMPLES).coerceAtLeast(0)
            val audioSlice = data.copyOfRange(sliceStart, totalSamples)
            turnJob?.cancel()
            turnJob = scope.launch(Dispatchers.Default) {
                val prob = runCatching { smartTurn(audioSlice) }.getOrNull()
                if (lastSpeechEnd == spokeEnd) {
                    val text = transcript?.takeIf { transcriptEnd == spokeEnd }
                    endingMs = TurnEndRules.judgeSilenceMs(prob, text, english)
                }
            }
        }

        fun clipWithSettle(): FloatArray {
            val start = (firstSpeech - LEAD_SAMPLES).coerceAtLeast(0)
            val end = lastSpeechEnd.coerceIn(start, totalSamples)
            val out = FloatArray((end - start) + SETTLE_SAMPLES)
            if (end > start) data.copyInto(out, 0, start, end)
            return out
        }

        fun cancelPending() {
            turnJob?.cancel()
            turnJob = null
        }
    }

    private fun FloatArray.takeLastSamples(max: Int): FloatArray =
        if (size <= max) this else copyOfRange(size - max, size)

    companion object {
        private const val RATE = TurnEndRules.MIC_SAMPLE_RATE
        const val DEFAULT_SPEECH_PROB = 0.50f
        private const val MIN_SPEECH_FRAMES = 4
        private const val PAUSE_SAMPLES = RATE / 4
        private const val LEAD_SAMPLES = RATE * 3 / 10
        private const val SETTLE_SAMPLES = RATE / 2
        private const val MAX_PRE_ROLL_SAMPLES = RATE * 6 / 10
        private const val PARTIAL_MIN_INTERVAL_SAMPLES = RATE
        private const val NO_SPEECH_SAMPLES = RATE * 7
        private const val MAX_UTTERANCE_SAMPLES = RATE * 120
    }
}
