package dev.icode.mobile.domain

/**
 * Live streaming output of the active assistant turn, exposed off [ICodeSnapshot] so per-token
 * deltas never trigger full-app snapshot updates or recompositions of unrelated screens.
 */
data class AssistantLiveState(
    val workspace: String? = null,
    val session: String? = null,
    val live: AssistantLive? = null,
) {
    /** The active live delta when it belongs to [workspace]/[session], or null otherwise. */
    fun forChat(workspace: String?, session: String?): AssistantLive? =
        live?.takeIf { this.workspace == workspace && this.session == session }

    /** Length signature used to notice incremental streaming growth without hashing full transcripts. */
    val length: Int get() = live?.let { it.reasoning.length + it.text.length } ?: 0
}
