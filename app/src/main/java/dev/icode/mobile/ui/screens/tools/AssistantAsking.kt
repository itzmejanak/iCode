package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantPlace
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.ui.LocalICodeSnapshot

/**
 * What the turn in hand waits on, each on its card: an approval, a pause, the model's questions, an MCP
 * server's question — under the chat on its page, and on their own over other apps while the turn works
 * on the phone (docs/voice-and-phone-control.md). An approval's details are its step's page in [rows],
 * [onOpen]ed there.
 */
@Composable
internal fun AssistantAsking(state: AssistantState, rows: List<AssistantEntry>, onOpen: (row: String, step: String?) -> Unit) {
    val turn = state.turn ?: return
    // Its gap to what is under it is that one's own top padding: one, not two.
    val modifier = Modifier.padding(start = IcodeSpacing.Space3, end = IcodeSpacing.Space3, top = IcodeSpacing.Space2)
    state.approval?.let { approval ->
        // Its details are its step's page, in the sheet of the run it is in.
        val asked = rows.firstNotNullOfOrNull { row ->
            (row as? AssistantEntry.Steps)?.steps?.firstOrNull { it.call.id == approval.call.id }?.let { row.key to it.key }
        }
        AssistantApprovalCard(approval, turn.workspace?.let(AssistantPlace::name), modifier, onDetails = asked?.let { (row, step) -> { onOpen(row, step) } })
    }
    state.pause?.let { AssistantPauseCard(it, modifier) }
    state.clarification?.let { AssistantQuestionsCard(it, modifier) }
    LocalICodeSnapshot.current.mcp.question?.let { McpQuestionCard(it, modifier) }
}
