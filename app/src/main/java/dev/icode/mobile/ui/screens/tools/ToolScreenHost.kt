package dev.icode.mobile.ui.screens.tools

import androidx.compose.runtime.Composable
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route

/**
 * Source control, editor tooling and panel frames.
 *
 * `else`: the routes of the other groups, which their own hosts draw.
 */
@Composable
fun ToolScreenHost(screen: Route, actions: NavigationActions) {
    when (screen) {
        Route.SourceControl -> SourceControlScreen(actions)
        Route.DiffView -> DiffViewScreen(actions)
        Route.BranchSelector -> BranchSelectorScreen(actions)
        Route.RepositorySelector -> RepositorySelectorScreen(actions)
        Route.GitHistory -> GitHistoryScreen(actions)
        Route.TerminalExpanded, Route.ProblemsPanel, Route.OutputPanel -> TerminalScreen(actions)
        Route.ConflictResolution -> ConflictResolutionScreen(actions)
        Route.CommitPush -> CommitPushScreen(actions)
        Route.PullFetchProgress -> PullProgressScreen(actions)
        Route.GitAuth -> GitAuthScreen(actions)
        Route.Assistant -> AssistantScreen(actions)
        else -> Unit
    }
}
