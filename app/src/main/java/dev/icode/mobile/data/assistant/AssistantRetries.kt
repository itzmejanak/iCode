package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.assistant.engine.EngineFailures
import dev.icode.mobile.domain.AssistantRetryPolicy
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay

/** Tries again what may work a moment later, whichever the provider: [AssistantRetryPolicy] says how often and after how long. */
internal object AssistantRetries {
    /** Runs [block] with the number of the try, from 0, until it works or trying is over; [waits] is told for how long, and its step by the seconds left. */
    suspend fun runWithRetry(waits: (millis: Long, step: (Long) -> String) -> Unit, block: suspend (attempt: Int) -> Unit) {
        var attempt = 0
        while (true) {
            try {
                return block(attempt)
            } catch (failure: Throwable) {
                if (failure is CancellationException) throw failure
                val cause = (failure as? AssistantTurnException)?.cause ?: failure
                val kind = EngineFailures.retryKind(cause) ?: EngineFailures.retryKind(failure)
                if (kind == null || attempt >= AssistantRetryPolicy.maxRetries(kind)) throw failure
                attempt++
                val asked = EngineFailures.retryAfterMillis(cause) ?: EngineFailures.retryAfterMillis(failure)
                val wait = AssistantRetryPolicy.delayMillis(kind, attempt, asked)
                val next = attempt
                waits(wait) { AssistantRetryPolicy.stepText(kind, next, it) }
                delay(wait)
            }
        }
    }
}
