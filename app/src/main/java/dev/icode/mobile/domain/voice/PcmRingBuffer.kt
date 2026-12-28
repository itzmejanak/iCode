package dev.icode.mobile.domain.voice

import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Bounded, thread-safe circular float PCM buffer (default 600 ms @ 16 kHz = 9,600 samples)
 * preserving leading audio across turn transitions and barge-in triggers so the first words are
 * never clipped (#80).
 */
class PcmRingBuffer(val capacitySamples: Int = DEFAULT_CAPACITY_SAMPLES) {
    init {
        require(capacitySamples > 0) { "capacitySamples must be positive" }
    }

    private val lock = Any()
    private val data = FloatArray(capacitySamples)
    private var writePos = 0
    private var count = 0

    fun write(samples: FloatArray) = synchronized(lock) {
        if (samples.isEmpty()) return@synchronized
        if (samples.size >= capacitySamples) {
            samples.copyInto(data, 0, samples.size - capacitySamples, samples.size)
            writePos = 0
            count = capacitySamples
            return@synchronized
        }
        val first = minOf(samples.size, capacitySamples - writePos)
        samples.copyInto(data, writePos, 0, first)
        val remaining = samples.size - first
        if (remaining > 0) samples.copyInto(data, 0, first, samples.size)
        writePos = (writePos + samples.size) % capacitySamples
        count = minOf(count + samples.size, capacitySamples)
    }

    /** Returns up to [capacitySamples] most recent samples in chronological order. */
    fun snapshot(): FloatArray = synchronized(lock) {
        if (count == 0) return@synchronized FloatArray(0)
        val out = FloatArray(count)
        val start = if (count < capacitySamples) 0 else writePos
        val first = minOf(count, capacitySamples - start)
        data.copyInto(out, 0, start, start + first)
        val remaining = count - first
        if (remaining > 0) data.copyInto(out, first, 0, remaining)
        out
    }

    fun clear() = synchronized(lock) {
        writePos = 0
        count = 0
    }

    companion object {
        /** 600 ms pre-roll window at 16 kHz. */
        const val DEFAULT_CAPACITY_SAMPLES = 9_600
        private const val FLOOR_DBFS = -52.0
        private const val CEIL_DBFS = -12.0

        /** Converts 16-bit little-endian mono PCM bytes into normalized `-1f..1f` floats. */
        fun pcm16ToFloat(pcm: ByteArray): FloatArray {
            val samples = pcm.size / 2
            return FloatArray(samples) { i ->
                val at = i * 2
                val raw = ((pcm[at].toInt() and 0xFF) or (pcm[at + 1].toInt() shl 8)).toShort()
                raw / 32_768f
            }
        }

        /** Converts normalized `-1f..1f` float samples into 16-bit little-endian mono PCM bytes. */
        fun floatToPcm16(samples: FloatArray): ByteArray {
            val out = ByteArray(samples.size * 2)
            for (i in samples.indices) {
                val v = (samples[i].coerceIn(-1f, 1f) * 32_767f).roundToInt().coerceIn(-32_768, 32_767)
                out[i * 2] = v.toByte()
                out[i * 2 + 1] = (v shr 8).toByte()
            }
            return out
        }

        fun rms(samples: FloatArray): Float {
            if (samples.isEmpty()) return 0f
            var sum = 0.0
            for (s in samples) sum += s * s
            return sqrt(sum / samples.size).toFloat()
        }

        /** Maps linear RMS amplitude (`0f..1f`) to perceptual `0f..1f` level for animations. */
        fun perceptualLevel(rms: Float): Float {
            val dbfs = 20.0 * log10(rms.toDouble().coerceAtLeast(1e-5))
            return ((dbfs - FLOOR_DBFS) / (CEIL_DBFS - FLOOR_DBFS)).toFloat().coerceIn(0f, 1f)
        }

        /** Inverse of [perceptualLevel] to compare playback loudness against linear mic RMS. */
        fun linearRmsFromLevel(level: Float): Float =
            if (level <= 0f) 0f else 10.0.pow((level.coerceIn(0f, 1f) * (CEIL_DBFS - FLOOR_DBFS) + FLOOR_DBFS) / 20.0).toFloat()
    }
}
