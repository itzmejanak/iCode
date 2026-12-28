package dev.icode.mobile.domain.voice

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Empirically tuned turn-endpointing rules and Whisper log-mel feature extraction for Pipecat
 * Smart Turn v3.2 (#80). Adapted from AlexanderDetkov/droid `Turn.kt` (GPL-3.0).
 */
object TurnEndRules {
    const val MIC_SAMPLE_RATE = 16_000
    const val DONE_SILENCE_MS = 900
    const val END_SILENCE_MS = 1_200
    const val LONG_SILENCE_MS = 2_500
    const val SURE_THRESHOLD = 0.95f

    private val WORD_TOKEN = Regex("[\\w'%$]+")
    private val SPLIT_WORDS = Regex("[\\s,.!?…]+")

    private val FILLERS = setOf("um", "uh", "er", "erm", "ah", "eh", "hmm", "hm", "mm", "uhm")

    private val BACKCHANNELS = setOf(
        "yeah", "yes", "yep", "right", "ok", "okay", "sure",
        "uh-huh", "mm-hmm", "got it", "i see", "mhmm", "mhm",
    )

    private val TRAILING = (
        "and but so or because cause nor then if when while although though unless until since whereas " +
            "um uh er erm ah eh hmm mm uhm like well also plus " +
            "the a an my your his her its our their some any each every " +
            "to of in on at for with from by about into onto over under between through than as via " +
            "is are was were am be been being have has had do does did will would can could should shall may might must " +
            "i we you he she they it's i'm i'd i'll we're you're there's what's which who whom whose just very"
        ).split(' ').toSet()

    private val UNFINISHED = FILLERS + (
        "and but so or because cause nor if when while although though unless until whereas " +
            "the a an my your his her its our their some any each every " +
            "to of for with from about into onto than via"
        ).split(' ').toSet()

    /**
     * Whether [text] reads as a finished English thought: not trailing off on ellipsis or a
     * continuation word, and (when [stop] is true) ending with sentence punctuation (`.`, `?`, `!`).
     */
    fun readsFinished(text: String, stop: Boolean = true): Boolean {
        val t = text.trim().trimEnd(' ', '"', '\'', '”', '’', ')')
        if (t.endsWith("...") || t.endsWith("…")) return false
        val end = t.lastOrNull() ?: return false
        if (stop && end !in ".?!") return false
        val last = WORD_TOKEN.findAll(t.lowercase()).lastOrNull()?.value ?: return false
        return end == '?' || last !in TRAILING
    }

    /**
     * Whether [text] ends where an English sentence cannot stop (colon, ellipsis, filler,
     * conjunction, article/possessive, or dangling preposition). Always waits [LONG_SILENCE_MS].
     */
    fun trailsOff(text: String): Boolean {
        val t = text.trim().trimEnd(' ', '"', '\'', '”', '’', ')')
        if (t.endsWith("...") || t.endsWith("…") || t.endsWith(":")) return true
        if (t.endsWith("?")) return false
        return WORD_TOKEN.findAll(t.lowercase()).lastOrNull()?.value in UNFINISHED
    }

    /** True when [text] contains only hesitation fillers ("um", "hmm", etc.), not a real request. */
    fun fillerOnly(text: String): Boolean {
        val words = text.lowercase().split(SPLIT_WORDS).filter { it.isNotEmpty() }
        return words.isNotEmpty() && words.all { it in FILLERS }
    }

    /** True for brief listener acknowledgments ("yeah", "uh-huh", "got it") that should not kill assistant speech. */
    fun isBackchannel(text: String): Boolean {
        val cleaned = text.trim().lowercase().trimEnd('.', ',', '!', '?')
        return cleaned.isNotEmpty() && cleaned in BACKCHANNELS
    }

    /**
     * Decides how many milliseconds of silence end the user's turn given Smart Turn probability
     * [smartTurnProb] (null when unavailable) and partial [transcript].
     */
    fun judgeSilenceMs(smartTurnProb: Float?, transcript: String?, english: Boolean = true): Int {
        if (smartTurnProb == null) {
            return if (english && transcript != null && trailsOff(transcript)) LONG_SILENCE_MS else END_SILENCE_MS
        }
        val soundsDone = smartTurnProb > 0.5f
        if (!english) return if (soundsDone) END_SILENCE_MS else LONG_SILENCE_MS
        val reads = transcript?.let { readsFinished(it) }
        val sure = smartTurnProb > SURE_THRESHOLD && transcript != null && readsFinished(transcript, stop = false)
        return when {
            transcript != null && trailsOff(transcript) -> LONG_SILENCE_MS
            soundsDone && (reads == true || sure) -> DONE_SILENCE_MS
            !soundsDone && reads != true -> LONG_SILENCE_MS
            else -> END_SILENCE_MS
        }
    }
}

/**
 * Computes Whisper's 80 × 800 Slaney log-mel feature tensor (row-major) from the last 8 seconds of
 * 16 kHz mono audio, padded on the left with silence, matching Pipecat Smart Turn v3.2 /
 * `transformers.WhisperFeatureExtractor`.
 */
object WhisperMelFeatures {
    private const val N_FFT = 400
    private const val HOP = 160
    private const val BINS = N_FFT / 2 + 1
    private const val MELS = 80
    private const val WINDOW = 8 * TurnEndRules.MIC_SAMPLE_RATE
    private const val FRAMES = WINDOW / HOP

    fun extract(audio: FloatArray): FloatArray {
        val x = FloatArray(WINDOW)
        val n = min(audio.size, WINDOW)
        audio.copyInto(x, WINDOW - n, audio.size - n, audio.size)
        var mean = 0.0
        for (v in x) mean += v
        mean /= WINDOW
        var variance = 0.0
        for (v in x) {
            val d = v - mean
            variance += d * d
        }
        variance /= WINDOW
        val scale = 1.0 / sqrt(variance + 1e-7)

        val half = N_FFT / 2
        val padded = FloatArray(WINDOW + N_FFT)
        for (i in padded.indices) {
            val j = i - half
            val k = when {
                j < 0 -> -j
                j >= WINDOW -> 2 * (WINDOW - 1) - j
                else -> j
            }
            padded[i] = ((x[k] - mean) * scale).toFloat()
        }

        val out = FloatArray(MELS * FRAMES)
        val frame = FloatArray(N_FFT)
        val power = FloatArray(BINS)
        val firstSound = WINDOW - n + half
        var paddingMel: FloatArray? = null
        var top = Float.NEGATIVE_INFINITY

        for (f in 0 until FRAMES) {
            val start = f * HOP
            val mel = if (start + N_FFT <= firstSound && paddingMel != null) {
                paddingMel
            } else {
                for (i in 0 until N_FFT) frame[i] = padded[start + i] * DftTables.window[i]
                for (k in 0 until BINS) {
                    var re = 0f
                    var im = 0f
                    val c = DftTables.cos[k]
                    val s = DftTables.sin[k]
                    for (i in 0 until N_FFT) {
                        re += frame[i] * c[i]
                        im += frame[i] * s[i]
                    }
                    power[k] = re * re + im * im
                }
                FloatArray(MELS) { m ->
                    val w = DftTables.mel[m]
                    var e = 0f
                    for (k in 0 until BINS) e += w[k] * power[k]
                    log10(max(e, 1e-10f))
                }.also { if (start + N_FFT <= firstSound) paddingMel = it }
            }
            for (m in 0 until MELS) {
                val value = mel[m]
                out[m * FRAMES + f] = value
                if (value > top) top = value
            }
        }
        val floor = top - 8f
        for (i in out.indices) out[i] = (max(out[i], floor) + 4f) / 4f
        return out
    }

    private object DftTables {
        val window = FloatArray(N_FFT) { (0.5 - 0.5 * cos(2 * PI * it / N_FFT)).toFloat() }
        val cos = Array(BINS) { k -> FloatArray(N_FFT) { i -> cos(2 * PI * ((k.toLong() * i) % N_FFT) / N_FFT).toFloat() } }
        val sin = Array(BINS) { k -> FloatArray(N_FFT) { i -> sin(2 * PI * ((k.toLong() * i) % N_FFT) / N_FFT).toFloat() } }
        val mel: Array<FloatArray> = run {
            fun toMel(hz: Double) = if (hz < 1000) 3 * hz / 200 else 15 + ln(hz / 1000) * 27 / ln(6.4)
            fun toHz(m: Double) = if (m < 15) 200 * m / 3 else 1000 * exp((m - 15) * ln(6.4) / 27)
            val top = toMel(TurnEndRules.MIC_SAMPLE_RATE / 2.0)
            val edges = DoubleArray(MELS + 2) { toHz(top * it / (MELS + 1)) }
            Array(MELS) { m ->
                val norm = 2.0 / (edges[m + 2] - edges[m])
                FloatArray(BINS) { k ->
                    val hz = k * (TurnEndRules.MIC_SAMPLE_RATE / 2.0) / (BINS - 1)
                    val down = (hz - edges[m]) / (edges[m + 1] - edges[m])
                    val up = (edges[m + 2] - hz) / (edges[m + 2] - edges[m + 1])
                    (max(0.0, min(down, up)) * norm).toFloat()
                }
            }
        }
    }
}
