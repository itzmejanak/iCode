package dev.icode.mobile.ui.screens.workspace

import dev.icode.mobile.domain.ContentSearchState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceSearchStateTest {
    private fun snapshot(
        query: String,
        matchCase: Boolean = false,
        wholeWord: Boolean = false,
        regex: Boolean = false,
        ignored: Boolean = false,
    ) = ContentSearchState(
        query = query,
        matchCase = matchCase,
        wholeWord = wholeWord,
        regex = regex,
        ignored = ignored,
        results = emptyList(),
        searchedFiles = 0,
        truncated = false,
    )

    @Test fun `reverting query A to B back to A dispatches again`() {
        val afterB = snapshot(query = "foobar")
        assertTrue(shouldDispatchWorkspaceSearch("foo", false, false, false, false, afterB))
    }

    @Test fun `flipping match case off after searching with it on dispatches again`() {
        val withCase = snapshot(query = "foo", matchCase = true)
        assertTrue(shouldDispatchWorkspaceSearch("foo", false, false, false, false, withCase))
    }

    @Test fun `matching snapshot skips dispatch and blank query skips dispatch`() {
        val current = snapshot(query = "foo", wholeWord = true)
        assertFalse(shouldDispatchWorkspaceSearch("foo", false, true, false, false, current))
        assertFalse(shouldDispatchWorkspaceSearch("", false, true, false, false, current))
    }

    @Test fun `clear runs for in-flight first search and non-empty snapshot only`() {
        assertTrue(shouldClearWorkspaceSearch("foo|false|false|false|false", ContentSearchState.Empty))
        assertFalse(shouldClearWorkspaceSearch(null, ContentSearchState.Empty))
        assertTrue(shouldClearWorkspaceSearch(null, snapshot(query = "foo")))
    }
}
