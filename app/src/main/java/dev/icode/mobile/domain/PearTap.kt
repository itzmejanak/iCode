package dev.icode.mobile.domain

/** Where a tap on the chat page's pear leads: to what it shows (docs/design-and-navigation.md). */
sealed interface PearTap {
    /** An answer is read aloud: it stops. */
    data object Silence : PearTap

    /** It is about another chat of the same place. */
    data class Chat(val session: String) : PearTap

    /** The step asked about, or the one that runs. */
    data class Step(val row: String, val step: String) : PearTap

    /** The end of the chat: its newest message, and any open question's card is right under it. */
    data object Newest : PearTap

    companion object {
        private val ENDS = setOf(PearState.Done, PearState.Celebrating, PearState.Error, PearState.Sad)

        /** [shown] by the pear over [state]'s chat and its [rows]; [asked] by the coding agents, in any chat. */
        fun of(shown: PearState, state: AssistantState, asked: List<AgentPendingAction>, rows: List<AssistantEntry>): PearTap {
            if (shown == PearState.Speaking) return Silence
            val chat = when {
                asked.isNotEmpty() -> asked.first().localSessionId.takeUnless { asked.any { it.localSessionId == null || it.localSessionId == state.session } }
                state.turn != null -> state.turn.session
                shown in ENDS -> state.ended?.session
                else -> null
            }
            if (chat != null && chat != state.session && state.sessions.any { it.id == chat }) return Chat(chat)
            if (!state.runningHere || asked.isNotEmpty()) return Newest
            val approval = state.approval?.call?.id
            val step = when {
                approval != null -> ChatFeedRules.step(rows) { it.call.id == approval }
                state.asking -> null
                else -> ChatFeedRules.step(rows) { it.status == AssistantStepStatus.Running }
            }
            return step?.let { (row, key) -> Step(row, key) } ?: Newest
        }
    }
}
