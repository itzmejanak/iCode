package dev.icode.mobile.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Ephemeral workspace-scoped UI triggers shared across workspace tools; reset on workspace switch. */
@Stable
internal class WorkspaceSignals {
    var pendingNewFile by mutableStateOf(false)
}

internal val LocalWorkspaceSignals = compositionLocalOf { WorkspaceSignals() }
