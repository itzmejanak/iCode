package dev.icode.mobile.navigation

import dev.icode.mobile.domain.setup.SetupState

/**
 * Where a launch leads, in one place (docs/first-start-and-setup.md): pure, so it is tested without Android.
 * What was asked for and is still coming holds nobody up: Home's bar says it.
 */
object OnboardingRoute {
    /** Null while the answers are not read yet, and nothing should move. */
    fun next(setup: SetupState, toolsPending: Boolean): Route? = when {
        !setup.loaded -> null
        setup.page != null -> Route.FirstStart
        else -> afterRuntime(setup, toolsPending)
    }

    /** Linux built anew has no tools yet: they are chosen once, unless the first start brings them. */
    fun afterRuntime(setup: SetupState, toolsPending: Boolean): Route =
        if (toolsPending && setup.wishes.tools == null) Route.RuntimeTools else Route.LauncherHome
}
