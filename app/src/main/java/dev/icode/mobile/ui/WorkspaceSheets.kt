package dev.icode.mobile.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeField
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.WorkspaceNameRules

/**
 * An empty workspace (design/v2/entry/Home Redesign.html), from Home and from Files: a name is all it needs. What is wrong
 * with it is said as it is typed. Made, it opens; what the backend refuses is said here ([PendingRequest]).
 */
@Composable
internal fun NewWorkspaceSheet(onDismiss: () -> Unit) {
    val gateway = LocalICodeGateway.current
    val workspaces = LocalICodeSnapshot.current.workspaces
    var name by rememberSaveable { mutableStateOf("") }
    val request = rememberPendingRequest(NEW, onDismiss)
    val problem = WorkspaceNameRules.newWorkspaceError(name) { taken -> workspaces.any { it.name == taken } }
    IcodeAskSheet("New workspace", "A folder of its own in iCode", onDismiss, face = { KitIcon(Icons.Outlined.Add, IcodeColors.Accent) }) {
        IcodeField("Name", name, { name = it; request.failure = null }, placeholder = "my-app", wrong = (problem ?: request.failure).takeIf { name.isNotEmpty() }, literal = true)
        IcodeButton(
            "Create and Open",
            { request.send { id -> gateway.dispatch(ICodeIntent.CreateWorkspace(name.trim(), id)) } },
            Modifier.fillMaxWidth(),
            enabled = problem == null,
            busy = request.waiting,
        )
    }
}

private const val NEW = "new"
