package dev.icode.mobile.domain.voice

import kotlin.math.ceil

/** How long one live turn took, in milliseconds from the end of the user's words; null where it did not get that far (#80). */
data class VoiceTurnTimes(val firstWords: Long? = null, val firstSound: Long? = null) {
    override fun toString(): String = "first words ${firstWords ?: "-"} ms, first sound ${firstSound ?: "-"} ms"
}

/** Nearest-rank P50, P90 and P95 of [count] measurements. */
data class Percentiles(val count: Int, val p50: Long, val p90: Long, val p95: Long) {
    companion object {
        fun of(values: List<Long>): Percentiles? {
            if (values.isEmpty()) return null
            val sorted = values.sorted()
            fun rank(p: Double) = sorted[(ceil(p * sorted.size).toInt() - 1).coerceIn(0, sorted.lastIndex)]
            return Percentiles(sorted.size, rank(0.50), rank(0.90), rank(0.95))
        }
    }
}
