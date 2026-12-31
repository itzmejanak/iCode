package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeConfirmSheet
import dev.icode.mobile.designsystem.IcodeDock
import dev.icode.mobile.designsystem.IcodeLiquidCard
import dev.icode.mobile.designsystem.IcodePageColumn
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeSpinner
import dev.icode.mobile.designsystem.IcodeTextButton
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.designsystem.MissingPage
import dev.icode.mobile.designsystem.MonoLine
import dev.icode.mobile.domain.BusyAction
import dev.icode.mobile.domain.GitInProgress
import dev.icode.mobile.domain.GitOperationState
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.RuntimeToolWork
import dev.icode.mobile.domain.RuntimeTools
import dev.icode.mobile.domain.countOf
import dev.icode.mobile.domain.isBusy
import dev.icode.mobile.domain.percentOf

/** Shown when the runtime has no `git` binary yet. */
@Composable
private fun GitUnavailableGate(
    operation: GitOperationState,
    installWork: RuntimeToolWork?,
    onInstall: () -> Unit,
    onOpenDownloads: (() -> Unit)?,
) {
    if (operation is GitOperationState.Running) {
        GatePage {
            IcodePageColumn(Modifier.weight(1f)) {
                IcodeLiquidCard(
                    progress = installWork?.fraction,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenDownloads,
                    footer = onOpenDownloads?.let { open ->
                        {
                            Spacer(Modifier.weight(1f))
                            IcodeTextButton("Open Downloads", open, compact = true)
                        }
                    },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space3),
                    ) {
                        IcodeSpinner(size = IcodeSizes.IconSm)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Micro)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2), verticalAlignment = Alignment.CenterVertically) {
                                Text(operation.label, style = IcodeType.Title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text(
                                    installWork?.fraction?.let(::percentOf) ?: installWork?.counts ?: "…",
                                    style = IcodeType.MonoSmall.copy(color = IcodeColors.Accent),
                                )
                            }
                            MonoLine(
                                installWork?.let { listOfNotNull(it.step, it.item).joinToString(" · ") } ?: "Starting…",
                                color = IcodeColors.TextSecondary,
                                style = IcodeType.MonoSmall,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        return
    }
    val failed = operation as? GitOperationState.Failed
    GatePage {
        MissingPage(
            title = if (failed != null) "Git could not be installed" else "Git is not installed",
            description = failed?.reason ?: "It shows changes, branches and commits.",
            modifier = Modifier.weight(1f),
            icon = Icons.Outlined.AccountTree,
            needed = true,
        ) { IcodeButton(if (failed != null) "Retry" else "Install Git", onInstall, Modifier.fillMaxWidth()) }
    }
}

/**
 * What Source Control shows before a repository Git can read: Git missing (a repository may well
 * exist on disk, so offering "Initialize Git" would be wrong), a repository Git cannot read
 * (neither "not a repository" nor "no changes"), or no repository at all.
 */
@Composable
internal fun SourceControlGate(
    state: ICodeSnapshot,
    dispatch: (ICodeIntent) -> Unit,
    onOpenDownloads: (() -> Unit)? = null,
) {
    val failure = state.gitFailure
    when {
        state.gitAvailable == false -> GitUnavailableGate(
            state.gitOperation,
            state.runtimeTools.installing(RuntimeTools.Git),
            onInstall = { dispatch(ICodeIntent.ProvisionGit) },
            onOpenDownloads = onOpenDownloads,
        )
        failure != null -> GitUnreadableGate(failure, state.isBusy(BusyAction.RefreshGit)) { dispatch(ICodeIntent.RefreshGit) }
        else -> GitInitializationGate(state.isBusy(BusyAction.InitializeGit)) { dispatch(ICodeIntent.InitializeGit) }
    }
}

/** Git ran and could not read the repository: its words, and a way to ask again once it is fixed. */
@Composable
private fun GitUnreadableGate(failure: String, retrying: Boolean, onRetry: () -> Unit) {
    GatePage {
        MissingPage(
            title = "Git cannot read this folder",
            description = "The files are untouched. Git said:",
            modifier = Modifier.weight(1f),
            icon = Icons.Outlined.AccountTree,
            needed = true,
        ) {
            MonoLine(failure, color = IcodeColors.Error, style = IcodeType.MonoSmall, maxLines = 6)
            IcodeButton("Check Again", onRetry, Modifier.fillMaxWidth(), busy = retrying)
        }
    }
}

@Composable
internal fun GitInitializationGate(initializing: Boolean, onInitialize: () -> Unit) {
    GatePage {
        MissingPage(
            title = "This folder is not a Git repository",
            description = "Start Git here to track changes, commit and branch.",
            modifier = Modifier.weight(1f),
            icon = Icons.Outlined.AccountTree,
            note = "Creates a local .git folder only. Your files stay where they are.",
        ) { IcodeButton("Initialize Git", onInitialize, Modifier.fillMaxWidth(), busy = initializing) }
    }
}

/** A gate's page: Source Control's bar, then what stands in the way and what to do about it. */
@Composable
private fun GatePage(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        IcodeTopBar("Source Control")
        content()
    }
}

/**
 * Git is in the middle of something, said on the bottom bar with the way out: without it, conflicted files
 * and a commit button do not tell that a merge is open, or that committing finishes it.
 */
@Composable
internal fun InProgressDock(inProgress: GitInProgress, conflicts: Int, onAbort: () -> Unit, aborting: Boolean) {
    val name = inProgress.word ?: return
    IcodeDock(
        "${name.replaceFirstChar(Char::uppercase)} in progress",
        if (conflicts > 0) "${countOf(conflicts, "file")} still conflicted" else "Commit to finish it",
        lead = { KitIcon(Icons.Outlined.AccountTree, IcodeColors.Amber) },
    ) { IcodeButton("Abort", onAbort, tone = ButtonTone.Other, mini = true, busy = aborting) }
}

/** Asks before [inProgress] is aborted: what was solved so far goes with it. */
@Composable
internal fun AbortSheet(inProgress: GitInProgress, onAbort: () -> Unit, onDismiss: () -> Unit) {
    val name = inProgress.word ?: return
    IcodeConfirmSheet(
        title = "Abort the $name?",
        message = if (inProgress == GitInProgress.Bisect) "Git goes back to where it began." else "What you solved so far is lost.",
        confirmLabel = "Abort $name",
        onConfirm = onAbort,
        onDismiss = onDismiss,
    )
}

/** What Git calls it; null when nothing is open. */
private val GitInProgress.word: String?
    get() = when (this) {
        GitInProgress.Merge -> "merge"
        GitInProgress.Rebase -> "rebase"
        GitInProgress.CherryPick -> "cherry-pick"
        GitInProgress.Revert -> "revert"
        GitInProgress.Bisect -> "bisect"
        GitInProgress.None -> null
    }
