package dev.icode.mobile.ui.screens.entry

import androidx.compose.runtime.Composable
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route

/**
 * Entry, setup, permission and launcher frames.
 *
 * `else`: the routes of the other groups, which their own hosts draw.
 */
@Composable
fun EntryScreenHost(screen: Route, actions: NavigationActions) {
    when (screen) {
        Route.Splash -> SplashScreen(actions)
        Route.RuntimeInstalling -> RuntimeInstallingScreen(actions)
        Route.RuntimeTools -> RuntimeToolsScreen(actions)
        Route.FirstStart -> FirstStartScreen(actions)
        Route.LauncherHome -> LauncherScreen(actions)
        Route.Workspaces -> FilesScreen(actions)
        Route.Import -> ImportScreen(actions)
        Route.ChooseDestination -> ClonePlaceScreen(actions)
        Route.Notifications -> NotificationsScreen(actions)
        Route.Downloads -> DownloadsScreen(actions)
        Route.CloneRepository -> CloneRepositoryScreen(actions)
        else -> Unit
    }
}
