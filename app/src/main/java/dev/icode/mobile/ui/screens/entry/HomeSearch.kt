package dev.icode.mobile.ui.screens.entry

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeFileLine
import dev.icode.mobile.designsystem.IcodeFrame
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeTopSearch
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.WorkspaceListRules
import dev.icode.mobile.domain.WorkspaceSummary
import dev.icode.mobile.ui.WorkspaceFolder

/**
 * Home while one looks for a workspace: every one iCode knows, by a part of its name, the one opened last first. Nothing is
 * read while typing. The keyboard's Go opens the first.
 */
@Composable
internal fun HomeSearch(query: String, onQuery: (String) -> Unit, workspaces: List<WorkspaceSummary>, onLeave: () -> Unit, onOpen: (WorkspaceSummary) -> Unit) {
    val found = remember(query, workspaces) { WorkspaceListRules.named(workspaces, query) }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.requestFocus() }
    BackHandler(onBack = onLeave)
    IcodeFrame(
        head = {
            IcodeTopSearch(query, onQuery, "Name of a workspace", onLeave, beside = false, inputModifier = Modifier.focusRequester(field), onGo = { found.firstOrNull()?.let(onOpen) })
        },
    ) {
        if (found.isEmpty()) {
            Text("No workspace called “${query.trim()}”", Modifier.padding(IcodeKit.Edge), style = IcodeType.Body.copy(color = IcodeColors.TextSecondary))
        }
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(found, key = { _, item -> item.location }) { at, item ->
                IcodeFileLine(item.name, { onOpen(item) }, picked = at == 0, roomy = true, sub = item.branch.orEmpty()) { WorkspaceFolder(item) }
            }
        }
    }
}
