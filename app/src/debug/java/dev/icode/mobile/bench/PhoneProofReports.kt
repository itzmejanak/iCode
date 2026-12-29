package dev.icode.mobile.bench

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/** What the page of one run has reported; [heardAt] is the page's clock at its last word, a change or a beat. */
internal data class ProofReport(val states: List<ProofState> = emptyList(), val heardAt: Long = 0L, val error: String? = null)

/**
 * What the test pages say, run by run: the web page through [PhoneProofServer], the native one itself.
 * Only a run that was [open]ed is listened to, so a page left from an earlier run cannot speak for the next.
 */
internal class ProofReports {
    private val reports = MutableStateFlow<Map<Int, ProofReport>>(emptyMap())

    fun open(run: Int) = reports.update { it + (run to ProofReport()) }

    fun knows(run: Int): Boolean = run in reports.value

    fun of(run: Int): ProofReport = reports.value[run] ?: ProofReport()

    /** The page's word [at] a moment: all its [items] after a change, null for a beat; and what broke it. */
    fun say(run: Int, at: Long, items: Map<String, ProofItem>?, error: String? = null) = reports.update { all ->
        val before = all[run] ?: return@update all
        all + (run to ProofReport(if (items == null) before.states else before.states + ProofState(at, items), at, before.error ?: error))
    }

    /** The report of [run] once the page has spoken after [at], and so shows what became of everything before; null when it does not. */
    suspend fun after(run: Int, at: Long, limitMillis: Long): ProofReport? =
        withTimeoutOrNull(limitMillis) { reports.first { all -> all[run]?.let { it.heardAt > at } == true }[run] }
}
