package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.EmptyState
import dev.icode.mobile.designsystem.IcodeListRow
import dev.icode.mobile.designsystem.IcodeSection
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.pear.Pear
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.AssistantPlace
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.ui.LocalICodeSnapshot
import kotlinx.coroutines.delay

/**
 * The face a new chat greets with: happy, but excited once where the page asked to be set up until now ([needsSetUp],
 * told apart from "not read yet" by [opened]).
 */
@Composable
internal fun rememberGreeting(opened: Boolean, needsSetUp: Boolean): PearState {
    var justSetUp by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(opened, needsSetUp) {
        if (!opened) return@LaunchedEffect
        if (!needsSetUp && justSetUp) delay(PearState.Excited.lasts ?: 0)
        justSetUp = needsSetUp
    }
    return if (justSetUp) PearState.Excited else PearState.Happy
}

/** An empty chat: the assistant, who [greets], and a few things to ask. */
@Composable
internal fun AssistantWelcome(state: AssistantState, greets: PearState, modifier: Modifier, onSuggestion: (String) -> Unit) {
    // The workspace's name; null for a chat in none, which works in `~` (docs/design-and-navigation.md).
    val workspace = state.workspace?.let(AssistantPlace::name)
    val activeAgent = LocalICodeSnapshot.current.codingAgents.activeAgent
    val asking = state.settings.mode == AssistantMode.Ask
    val planning = state.settings.mode == AssistantMode.Plan
    val orchestrating = state.settings.mode == AssistantMode.Orchestrator
    Box(modifier.fillMaxWidth()) {
        Column(
            Modifier.align(Alignment.Center).verticalScroll(rememberScrollState()).widthIn(max = IcodeSizes.ContentMaxWidth).padding(IcodeSpacing.Gutter),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(IcodeSpacing.SectionGap),
        ) {
            EmptyState(
                title = when {
                    asking -> workspace?.let { "Ask about $it" } ?: "Ask anything"
                    planning -> workspace?.let { "Plan for $it" } ?: "Plan with the assistant"
                    orchestrating -> "Build with orchestration"
                    else -> "Build with the assistant"
                },
                description = when {
                    asking -> if (workspace != null) "It reads this workspace to answer, and changes nothing." else "It reads to answer, and changes nothing."
                    planning -> "It reads everything to understand and plan. It never changes files or runs commands."
                    orchestrating -> "It plans, implements and verifies step by step, reporting what it did."
                    else -> (if (workspace != null) "It reads and changes $workspace's files and runs commands in its terminal. " else "It works from ~ and runs commands in its terminal. ") +
                        "${permissionLine(state.permission, workspace, activeAgent)}."
                },
                mark = { Pear(greets, Modifier.size(IcodeSizes.PearLg)) },
            )
            IcodeSection {
                when {
                    asking -> ASK_SUGGESTIONS
                    planning -> PLAN_SUGGESTIONS
                    orchestrating -> ORCHESTRATOR_SUGGESTIONS
                    else -> CODE_SUGGESTIONS
                }.forEach { suggestion ->
                    IcodeListRow(title = suggestion, card = true, onClick = { onSuggestion(suggestion) }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

private val CODE_SUGGESTIONS = listOf(
    "Explain how this project is organized",
    "Review my uncommitted changes",
    "Add a README for this project",
)

private val PLAN_SUGGESTIONS = listOf(
    "Analyze the architecture and suggest improvements",
    "Plan how to add authentication",
    "What would it take to add dark mode?",
)

private val ASK_SUGGESTIONS = listOf(
    "Explain how this project is organized",
    "Where does the app start?",
    "What do my uncommitted changes do?",
)

private val ORCHESTRATOR_SUGGESTIONS = listOf(
    "Add a new settings screen with search",
    "Refactor the gateway into smaller coordinators",
    "Set up CI with GitHub Actions",
)
