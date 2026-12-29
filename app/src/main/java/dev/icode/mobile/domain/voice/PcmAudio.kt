package dev.icode.mobile.domain.voice

import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The one owner of 16-bit little-endian mono PCM arithmetic: conversions, loudness, and the level animations follow. */
object PcmAudio {
    private const val FLOOR_DBFS = -52.0
    private const val CEIL_DBFS = -12.0

    /** Converts 16-bit little-endian mono PCM bytes into normalized `-1f..1f` floats. */
    fun toFloat(pcm: ByteArray): FloatArray = FloatArray(pcm.size / 2) { i ->
        val at = i * 2
        ((pcm[at].toInt() and 0xFF) or (pcm[at + 1].toInt() shl 8)).toShort() / 32_768f
    }

    /** Converts normalized `-1f..1f` float samples into 16-bit little-endian mono PCM bytes. */
    fun toPcm16(samples: FloatArray): ByteArray {
        val out = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val v = (samples[i].coerceIn(-1f, 1f) * 32_767f).roundToInt()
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

    /** Maps linear RMS amplitude (`0f..1f`) to the perceptual `0f..1f` level the animations follow. */
    fun level(rms: Float): Float {
        val dbfs = 20.0 * log10(rms.toDouble().coerceAtLeast(1e-5))
        return ((dbfs - FLOOR_DBFS) / (CEIL_DBFS - FLOOR_DBFS)).toFloat().coerceIn(0f, 1f)
    }
}
