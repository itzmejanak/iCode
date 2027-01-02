package dev.icode.mobile.ui.screens.entry

import android.content.ClipboardManager
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeBarKey
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeChoice
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeField
import dev.icode.mobile.designsystem.IcodeFoot
import dev.icode.mobile.designsystem.IcodeFrame
import dev.icode.mobile.designsystem.IcodeIcons
import dev.icode.mobile.designsystem.IcodeJob
import dev.icode.mobile.designsystem.IcodeOption
import dev.icode.mobile.designsystem.IcodeRowsBody
import dev.icode.mobile.designsystem.IcodeRowsLabel
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeTopBar
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.GitOperationState
import dev.icode.mobile.domain.GitProvider
import dev.icode.mobile.domain.GitRemoteRules
import dev.icode.mobile.domain.GitTrouble
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ProjectDestination
import dev.icode.mobile.domain.WorkspaceNameRules
import dev.icode.mobile.domain.WorkspaceRuntimePath
import dev.icode.mobile.domain.files.FilesRules
import dev.icode.mobile.domain.setup.SetupDefaults
import dev.icode.mobile.navigation.NavigationActions
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.FileTypeIcon
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.SheetIcon

/**
 * v2 Clone screen (design/v2/entry/Import and Clone Redesign.html): one address field with Paste;
 * once valid, reveals what you get (name & destination sheet, branch sheet, host account) and starts
 * the clone in the background without opening a dedicated progress screen.
 */
@Composable
fun CloneRepositoryScreen(actions: NavigationActions) {
    val gateway = LocalICodeGateway.current
    val state = LocalICodeSnapshot.current
    val context = LocalContext.current
    var url by remember { mutableStateOf(state.cloneUrl) }
    var name by remember { mutableStateOf(state.cloneName) }
    var branch by remember { mutableStateOf(state.cloneBranch) }
    var whereOpen by rememberSaveable { mutableStateOf(false) }
    var branchOpen by rememberSaveable { mutableStateOf(false) }
    var editedUrl by remember { mutableStateOf(false) }

    fun keepForm(nextUrl: String = url, nextName: String = name, nextBranch: String = branch) =
        gateway.dispatch(ICodeIntent.UpdateCloneForm(nextUrl, nextName, nextBranch))

    val parsed = GitRemoteRules.parseAddress(url)
    val effectiveName = name.ifBlank { parsed?.name.orEmpty() }
    val destination = state.projectDestination
    val nameProblem = WorkspaceNameRules.projectNameError(effectiveName, destination) { taken ->
        state.workspaces.any { it.name == taken }
    }
    val branchError = branch.trim().takeIf { it.isNotEmpty() }?.let(GitRemoteRules::branchError)
    val lastAsked = state.gitTransfer?.asked as? ICodeIntent.CloneRepository
    val lastFailed = (state.gitOperation as? GitOperationState.Failed)?.takeIf {
        !editedUrl && lastAsked?.url == (parsed?.normalizedUrl ?: url.trim())
    }
    val remoteWrong = lastFailed?.let { failed ->
        if (GitTrouble.of((failed.output + failed.reason).joinToString("\n")) == GitTrouble.Missing) "Nothing is at this address"
        else null
    }
    val addrWrong = when {
        url.isNotEmpty() -> GitRemoteRules.urlError(url) ?: remoteWrong
        else -> null
    }
    val gitMissing = state.gitAvailable == false
    val canClone = parsed != null && addrWrong == null && nameProblem == null && branchError == null && !gitMissing
    val footHint = when {
        url.isBlank() -> "Type or paste an address"
        addrWrong != null -> "First change the address"
        parsed == null -> "Something is missing in it"
        gitMissing -> "Git is needed first"
        nameProblem != null -> "Choose another name"
        branchError != null -> "Check the branch name"
        else -> "You can go on meanwhile"
    }

    fun applyUrl(next: String) {
        val nextName = if (name.isEmpty() || name == directoryNameFor(url)) directoryNameFor(next) else name
        url = next
        name = nextName
        editedUrl = true
        keepForm(next, nextName, branch)
    }

    IcodeFrame(
        head = { IcodeTopBar("Clone", onBack = actions.back) },
        bar = {
            IcodeFoot(footHint) {
                IcodeButton(
                    "Clone",
                    {
                        val target = parsed ?: return@IcodeButton
                        gateway.dispatch(
                            ICodeIntent.CloneRepository(
                                url = target.normalizedUrl,
                                directoryName = effectiveName.trim(),
                                branch = branch.trim(),
                                into = destination?.location,
                            ),
                        )
                        actions.back()
                    },
                    enabled = canClone,
                    busy = state.gitOperation is GitOperationState.Running,
                )
            }
        },
    ) {
        IcodeRowsBody(Modifier.weight(1f)) {
            IcodeField(
                label = "Address",
                value = url,
                onValueChange = ::applyUrl,
                placeholder = "github.com/owner/name",
                wrong = addrWrong,
                literal = true,
                end = {
                    if (url.isNotEmpty()) {
                        IcodeBarKey(Icons.Outlined.Close, "Clear", { applyUrl(""); gateway.dispatch(ICodeIntent.ChooseDestination(null)) })
                    } else {
                        IcodeBarKey(Icons.Outlined.ContentPaste, "Paste", {
                            val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
                            if (!clip.isNullOrEmpty()) applyUrl(clip)
                        })
                    }
                },
            )
            if (parsed == null || addrWrong != null) {
                Text("From GitHub, GitLab, Bitbucket or your own server.", style = IcodeType.Body.copy(color = IcodeColors.TextSecondary))
            } else {
                IcodeRowsLabel("What you get")
                val placeWords = nameProblem ?: destination?.let { "In ${FilesRules.inside(it.displayPath + "/")}" } ?: "A new workspace"
                if (nameProblem != null) {
                    IcodeJob(Icons.Outlined.Folder, effectiveName.ifBlank { parsed.name }, placeWords, 1f, tone = IcodeTone.Error, onClick = { whereOpen = true })
                } else {
                    IcodeChoice(Icons.Outlined.Folder, effectiveName, placeWords, onClick = { whereOpen = true }, lead = { FileTypeIcon(effectiveName, folder = true, size = IcodeSizes.IconLg) }) { Chevron() }
                }
                IcodeChoice(
                    IcodeIcons.Branch,
                    "Branch",
                    branchError ?: branch.ifBlank { "The main one" },
                    tone = if (branchError != null) IcodeTone.Error else IcodeTone.Neutral,
                    onClick = { branchOpen = true },
                ) { Chevron() }
                val account = state.gitAuth.httpsAccount?.takeIf { it.endsWith("@${parsed.host}") }?.removeSuffix("@${parsed.host}")
                IcodeChoice(
                    Icons.Outlined.Person,
                    parsed.host,
                    account?.let { if (it == GitProvider.TOKEN_ALONE) "You are signed in" else "As $it" } ?: "Only for private code",
                    onClick = { actions.navigate(Route.GitAuth) },
                ) {
                    if (account != null) Chevron()
                    else IcodeButton("Sign In", { actions.navigate(Route.GitAuth) }, tone = ButtonTone.Other, mini = true)
                }
            }
            if (gitMissing) {
                IcodeJob(Icons.Outlined.Terminal, "Git is not installed", if (state.runtimeHealthy) "It comes in a moment" else "It comes with Linux, ${ByteSize.fromMegabytes(SetupDefaults.LINUX_MB)}", 1f, tone = IcodeTone.Warning, opens = false) {
                    IcodeButton("Install", { gateway.dispatch(ICodeIntent.ProvisionGit) }, mini = true)
                }
            }
        }
    }

    if (whereOpen && parsed != null) {
        CloneWhereSheet(
            name = effectiveName,
            destination = destination,
            problem = nameProblem,
            onName = { name = it; keepForm(url, it, branch) },
            onNewWorkspace = { gateway.dispatch(ICodeIntent.ChooseDestination(null)) },
            onPickFolder = { whereOpen = false; actions.navigate(Route.ChooseDestination) },
            onClose = { whereOpen = false },
        )
    }
    if (branchOpen) {
        CloneBranchSheet(
            branch = branch,
            error = branchError,
            onBranch = { branch = it; keepForm(url, name, it) },
            onClose = { branchOpen = false },
        )
    }
}

@Composable
private fun CloneWhereSheet(
    name: String,
    destination: ProjectDestination?,
    problem: String?,
    onName: (String) -> Unit,
    onNewWorkspace: () -> Unit,
    onPickFolder: () -> Unit,
    onClose: () -> Unit,
) {
    IcodeAskSheet("Where it goes", "", onClose, face = { SheetIcon(name.ifBlank { "repo" }, folder = true) }) {
        IcodeField("Name", name, onName, placeholder = "my-app", wrong = problem.takeIf { name.isNotEmpty() }, literal = true)
        IcodeOption("A new workspace", WorkspaceRuntimePath.of(name.trim()), destination == null, onNewWorkspace)
        IcodeOption("In a workspace", destination?.let { FilesRules.inside(it.displayPath + "/") } ?: "You choose the folder", destination != null, onPickFolder) { Chevron() }
        IcodeButton("Done", onClose, Modifier.fillMaxWidth(), enabled = name.isNotBlank() && problem == null)
    }
}

@Composable
private fun CloneBranchSheet(branch: String, error: String?, onBranch: (String) -> Unit, onClose: () -> Unit) {
    IcodeAskSheet("Which branch?", "The others can be fetched later", onClose, face = { KitIcon(IcodeIcons.Branch, IcodeColors.TextSecondary) }) {
        IcodeField("Leave empty for the main one", branch, onBranch, placeholder = "main", wrong = error, literal = true)
        IcodeButton("Done", onClose, Modifier.fillMaxWidth(), enabled = error == null)
    }
}

/**
 * The name Git would give the folder for [url], proposed as the workspace's name.
 * Delegates to [GitRemoteRules.directoryName] so one authoritative parser governs Clone.
 */
internal fun directoryNameFor(url: String): String = GitRemoteRules.directoryName(url)
