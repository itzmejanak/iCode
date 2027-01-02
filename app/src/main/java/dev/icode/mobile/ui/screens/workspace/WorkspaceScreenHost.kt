package dev.icode.mobile.ui.screens.workspace

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.LocalICodeSnapshot

/**
 * Workspace shell frames: explorer, editor, and search.
 *
 * `else`: the routes of the other groups, which their own hosts draw.
 */
@Composable
fun WorkspaceScreenHost(screen: Route, actions: NavigationActions) {
    when (screen) {
        Route.WorkspaceExplorer -> WorkspaceExplorerScreen(actions)
        Route.WorkspaceEditor ->
            if (LocalICodeSnapshot.current.activeDocument == null) {
                LaunchedEffect(Unit) { actions.navigate(Route.WorkspaceExplorer) }
                WorkspaceExplorerScreen(actions)
            } else {
                WorkspaceEditorScreen(actions)
            }
        Route.WorkspaceSearch -> WorkspaceSearchScreen(actions)
        else -> Unit
    }
}
