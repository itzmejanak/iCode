package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkspaceLayoutTest {
    @Test fun `round-trips encoded layout cleanly`() {
        val layout = WorkspaceLayout(
            tools = ToolsLayout.Right,
            roomyRows = true,
            gitWords = true,
            openEditors = false,
            toolsBesideCode = true,
            statusBar = false,
        )
        assertEquals(layout, WorkspaceLayout.decode(layout.encode()))
    }

    @Test fun `handles missing keys, unknown future keys, blank and corrupt values`() {
        assertNull(WorkspaceLayout.decode(null))
        assertNull(WorkspaceLayout.decode("   "))
        assertNull(WorkspaceLayout.decode("garbage"))
        assertNull(WorkspaceLayout.decode("tools=Diagonal,roomy=1"))
        val partial = WorkspaceLayout.decode("tools=Bottom,futureKey=yes,gitWords=1")
        assertEquals(WorkspaceLayout(tools = ToolsLayout.Bottom, gitWords = true), partial)
    }

    @Test fun `summary matches scope and tool placement`() {
        assertEquals("Tools on the left, as everywhere", WorkspaceLayout().summary(onlyHere = false))
        assertEquals("Tools on the right, only here", WorkspaceLayout(tools = ToolsLayout.Right).summary(onlyHere = true))
        assertEquals("Tools at the bottom, as everywhere", WorkspaceLayout(tools = ToolsLayout.Bottom).summary(onlyHere = false))
    }
}
