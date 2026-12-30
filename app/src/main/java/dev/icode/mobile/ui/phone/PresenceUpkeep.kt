package dev.icode.mobile.ui.phone

import androidx.compose.runtime.snapshotFlow
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantStepRules
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** The panel leaves what is no longer there: a message, a step or a chat that [assistant] has lost. */
internal fun PhonePresence.reconcile(assistant: AssistantState) {
    if (!nav.canPop && renamingSessionId == null) return
    val rows = AssistantStepRules.rows(AssistantRules.entries(assistant))
    val entryKeys = rows.mapTo(HashSet()) { it.key }
    val stepKeys = HashSet<String>()
    rows.forEach { row ->
        when (row) {
            is AssistantEntry.Step -> stepKeys += row.key
            is AssistantEntry.Steps -> row.steps.forEach { stepKeys += it.key }
            else -> Unit
        }
    }
    reconcile(entryKeys, stepKeys, assistant.sessions.mapTo(HashSet()) { it.id })
}

/**
 * The Done note and what the bubble says of its own each show for a moment ([PearMoments]), the end of a turn once the
 * bubble is [free] to. [show] puts what is left on screen.
 */
internal suspend fun PhonePresence.passing(free: () -> Boolean, show: () -> Unit): Unit = coroutineScope {
    launch {
        snapshotFlow { note }.collectLatest { note ->
            if (note == null) return@collectLatest
            delay(DONE_MILLIS)
            noted()
            show()
        }
    }
    launch { moments.passing(free, show) }
}

private const val DONE_MILLIS = 5_000L
