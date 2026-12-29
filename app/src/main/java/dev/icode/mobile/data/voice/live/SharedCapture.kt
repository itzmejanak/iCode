package dev.icode.mobile.data.voice.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn

/**
 * One microphone for everyone who listens at the same time (#80): the first listener opens [source],
 * the last one closes it, and a listener who joins while it is open loses nothing — with `lead` it
 * also gets the last [leadFrames], so the words that made the assistant stop are heard from their
 * start. Closed, nothing is kept.
 */
internal class SharedCapture(
    scope: CoroutineScope,
    source: Flow<LiveAudioFrame>,
    leadFrames: Int = LEAD_FRAMES,
    private val now: () -> Long = System::nanoTime,
) {
    // A failure travels as a value: thrown inside shareIn it would reach the scope, not the listeners.
    private val shared = source.map { Result.success(it) }
        .catch { emit(Result.failure(it)) }
        .shareIn(scope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), replay = leadFrames)

    /** The frames from now on; with [lead], preceded by those just heard, if someone was already listening. */
    fun frames(lead: Boolean = false): Flow<LiveAudioFrame> = flow {
        val since = if (lead) Long.MIN_VALUE else now()
        emitAll(shared.map { it.getOrThrow() }.filter { it.timestampNs >= since })
    }

    companion object {
        /** About 600 ms of 32 ms frames. */
        const val LEAD_FRAMES = 19
    }
}
