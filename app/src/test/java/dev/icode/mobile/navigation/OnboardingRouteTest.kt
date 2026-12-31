package dev.icode.mobile.navigation

import dev.icode.mobile.domain.setup.SetupPage
import dev.icode.mobile.domain.setup.SetupState
import dev.icode.mobile.domain.setup.SetupWishes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where a launch leads: the pages not answered yet, the tools of a Linux built anew, else Home. */
class OnboardingRouteTest {
    private val done = SetupState(loaded = true)

    @Test
    fun `nothing moves before the answers are read`() {
        assertNull(OnboardingRoute.next(SetupState(answered = emptySet()), toolsPending = false))
    }

    @Test
    fun `the pages come until each is answered`() {
        val pages = SetupPage.entries
        for (count in 0 until pages.size) {
            val setup = done.copy(answered = pages.take(count).toSet())
            assertEquals(Route.FirstStart, OnboardingRoute.next(setup, toolsPending = true))
            assertEquals(pages[count], setup.page)
        }
        assertEquals(Route.LauncherHome, OnboardingRoute.next(done, toolsPending = false))
    }

    @Test
    fun `a setup on its way holds nobody up`() {
        val wishes = SetupWishes(tools = setOf("git"))
        assertEquals(Route.LauncherHome, OnboardingRoute.next(done.copy(wishes = wishes), toolsPending = true))
    }

    @Test
    fun `a Linux built anew asks once for its tools`() {
        assertEquals(Route.RuntimeTools, OnboardingRoute.next(done, toolsPending = true))
        assertEquals(Route.RuntimeTools, OnboardingRoute.afterRuntime(done, toolsPending = true))
        assertEquals(Route.LauncherHome, OnboardingRoute.afterRuntime(done, toolsPending = false))
    }
}
