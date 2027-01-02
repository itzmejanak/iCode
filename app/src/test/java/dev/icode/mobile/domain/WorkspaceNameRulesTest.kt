package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WorkspaceNameRulesTest {
    @Test
    fun `accepts ordinary project names`() {
        assertNull(WorkspaceNameRules.validationError("icode-mobile"))
    }

    @Test
    fun `rejects empty traversal and separators`() {
        assertNotNull(WorkspaceNameRules.validationError("  "))
        assertNotNull(WorkspaceNameRules.validationError(".."))
        assertNotNull(WorkspaceNameRules.validationError("parent/child"))
        assertNotNull(WorkspaceNameRules.validationError("parent\\child"))
    }

    @Test
    fun `limits encoded name length rather than character count`() {
        assertNull(WorkspaceNameRules.validationError("a".repeat(255)))
        assertNotNull(WorkspaceNameRules.validationError("é".repeat(128)))
    }

    @Test
    fun `file names keep extensions but reject traversal and git metadata`() {
        assertNull(WorkspaceNameRules.fileValidationError("App.tsx"))
        assertNull(WorkspaceNameRules.fileValidationError(".env"))
        assertNotNull(WorkspaceNameRules.fileValidationError("../App.tsx"))
        assertNotNull(WorkspaceNameRules.fileValidationError(".git"))
        assertNotNull(WorkspaceNameRules.fileValidationError("  "))
    }

    @Test
    fun `workspace subfolder cannot replace git metadata`() {
        assertNotNull(WorkspaceNameRules.workspaceFolderValidationError(".git"))
        assertNull(WorkspaceNameRules.workspaceFolderValidationError(".github"))
    }

    @Test
    fun `a new workspace's name is a folder name, not iCode's staging, and not taken`() {
        val taken = setOf("app")
        assertNull(WorkspaceNameRules.newWorkspaceError(" site ") { it in taken })
        assertEquals("app is there already", WorkspaceNameRules.newWorkspaceError(" app ") { it in taken })
        assertEquals("A workspace name cannot start with a dot", WorkspaceNameRules.newWorkspaceError(".clone-1") { false })
        assertNotNull(WorkspaceNameRules.newWorkspaceError("a/b") { false })
    }

    @Test
    fun `a project's name is checked where it will land, and its path says where`() {
        val tools = ProjectDestination("/data/w/tools", "/workspace/tools", taken = setOf("cli"))
        val workspaces = setOf("tools")
        assertEquals("tools is there already", WorkspaceNameRules.projectNameError("tools", null) { it in workspaces })
        assertEquals(null, WorkspaceNameRules.projectNameError("tools", tools) { it in workspaces })
        assertEquals("cli is there already", WorkspaceNameRules.projectNameError("cli", tools) { false })
        assertEquals(null, WorkspaceNameRules.projectNameError(".config", tools) { false })
        assertEquals("/workspace/tools/api", WorkspaceRuntimePath.of("api", tools))
        assertEquals("/workspace/api", WorkspaceRuntimePath.of("api", null))
    }

    @Test
    fun `a path in a workspace is named as the runtime names it`() {
        val root = "/data/user/0/dev.icode.mobile/files/workspaces/app"
        assertEquals("/workspace/app/src/Main.kt", WorkspaceRuntimePath.within(root, "/workspace/app", "$root/src/Main.kt"))
        assertEquals("/workspace/app", WorkspaceRuntimePath.within(root, "/workspace/app", root))
    }

    @Test
    fun `the open workspace's paths are named as the runtime names them, and without one as they are`() {
        val root = "/data/user/0/dev.icode.mobile/files/workspaces/app"
        val open = paletteReadySnapshot.copy(activePath = "/workspace/app", activeWorkspaceLocation = root)
        assertEquals("/workspace/app/src/Main.kt", open.runtimePathOf("$root/src/Main.kt"))
        assertEquals("$root/src/Main.kt", open.copy(activeWorkspaceLocation = null).runtimePathOf("$root/src/Main.kt"))
    }

    @Test
    fun `inline names reject duplicates except the item's own current name`() {
        val siblings = setOf("app.css", "components")
        assertNull(WorkspaceNameRules.inlineNameError("utils.ts", folder = false, siblingNames = siblings))
        assertNull(WorkspaceNameRules.inlineNameError("utils", folder = true, siblingNames = siblings))
        assertEquals("app.css is there already", WorkspaceNameRules.inlineNameError(" app.css ", folder = false, siblingNames = siblings))
        assertNull(WorkspaceNameRules.inlineNameError("app.css", folder = false, siblingNames = siblings, currentName = "app.css"))
        assertEquals("components is there already", WorkspaceNameRules.inlineNameError("components", folder = true, siblingNames = siblings))
        assertNotNull(WorkspaceNameRules.inlineNameError("a/b", folder = false, siblingNames = siblings))
        assertNotNull(WorkspaceNameRules.inlineNameError(".git", folder = true, siblingNames = siblings))
        assertNotNull(WorkspaceNameRules.inlineNameError("   ", folder = false, siblingNames = siblings))
    }
}
