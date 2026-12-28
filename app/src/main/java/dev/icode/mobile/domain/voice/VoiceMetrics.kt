package dev.icode.mobile.domain.voice

import kotlin.math.ceil

/** Per-turn latency and resource sample captured without storing transcript text (#80). */
data class VoiceTurnSample(
    val turnId: Long,
    val sttEndpointMs: Long? = null,
    val sttFinalMs: Long? = null,
    val llmTtftMs: Long? = null,
    val llmTokensPerSec: Float? = null,
    val ttsFirstAudioMs: Long? = null,
    val speechEndToFirstAudioMs: Long? = null,
    val maxInterSentenceGapMs: Long? = null,
    val bargeInDetectMs: Long? = null,
    val bargeInStopMs: Long? = null,
    val rssMb: Int? = null,
    val interrupted: Boolean = false,
)

/** Nearest-rank P50 / P90 / P95 summary across [count] non-null millisecond samples. */
data class PercentileSummary(
    val count: Int,
    val p50: Long,
    val p90: Long,
    val p95: Long,
)

/** Aggregated voice-pipeline benchmark statistics for reporting and regression checks (#80). */
data class VoiceMetricsSummary(
    val totalTurns: Int,
    val interruptedTurns: Int,
    val sttEndpoint: PercentileSummary? = null,
    val sttFinal: PercentileSummary? = null,
    val llmTtft: PercentileSummary? = null,
    val ttsFirstAudio: PercentileSummary? = null,
    val speechEndToFirstAudio: PercentileSummary? = null,
    val maxInterSentenceGap: PercentileSummary? = null,
    val bargeInDetect: PercentileSummary? = null,
    val bargeInStop: PercentileSummary? = null,
    val peakRssMb: Int? = null,
)

/** Bounded, thread-safe ring buffer of [VoiceTurnSample] measurements (#80). */
class VoiceMetrics(private val capacity: Int = 100) {
    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    private val lock = Any()
    private val buffer = ArrayDeque<VoiceTurnSample>(capacity)

    fun record(sample: VoiceTurnSample) = synchronized(lock) {
        if (buffer.size >= capacity) buffer.removeFirst()
        buffer.addLast(sample)
    }

    fun samples(): List<VoiceTurnSample> = synchronized(lock) { buffer.toList() }

    fun reset() = synchronized(lock) { buffer.clear() }

    fun summary(): VoiceMetricsSummary {
        val snapshot = samples()
        return VoiceMetricsSummary(
            totalTurns = snapshot.size,
            interruptedTurns = snapshot.count { it.interrupted },
            sttEndpoint = percentile(snapshot.mapNotNull { it.sttEndpointMs }),
            sttFinal = percentile(snapshot.mapNotNull { it.sttFinalMs }),
            llmTtft = percentile(snapshot.mapNotNull { it.llmTtftMs }),
            ttsFirstAudio = percentile(snapshot.mapNotNull { it.ttsFirstAudioMs }),
            speechEndToFirstAudio = percentile(snapshot.mapNotNull { it.speechEndToFirstAudioMs }),
            maxInterSentenceGap = percentile(snapshot.mapNotNull { it.maxInterSentenceGapMs }),
            bargeInDetect = percentile(snapshot.mapNotNull { it.bargeInDetectMs }),
            bargeInStop = percentile(snapshot.mapNotNull { it.bargeInStopMs }),
            peakRssMb = snapshot.mapNotNull { it.rssMb }.maxOrNull(),
        )
    }

    companion object {
        /** Computes nearest-rank P50, P90, and P95 from [values], or null when empty. */
        fun percentile(values: List<Long>): PercentileSummary? {
            if (values.isEmpty()) return null
            val sorted = values.sorted()
            fun rank(p: Double): Long {
                val index = (ceil(p * sorted.size).toInt() - 1).coerceIn(0, sorted.lastIndex)
                return sorted[index]
            }
            return PercentileSummary(
                count = sorted.size,
                p50 = rank(0.50),
                p90 = rank(0.90),
                p95 = rank(0.95),
            )
        }
    }
}
