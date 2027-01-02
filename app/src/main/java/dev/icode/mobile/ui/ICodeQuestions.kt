package dev.icode.mobile.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.DangerButton
import dev.icode.mobile.designsystem.IcodeConfirmSheet
import dev.icode.mobile.designsystem.IcodeSaveDiscardSheet
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.ICodeEffect
import dev.icode.mobile.domain.ICodeGateway
import dev.icode.mobile.domain.ICodeIntent
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.countOf
import dev.icode.mobile.navigation.Route
import dev.icode.mobile.ui.screens.recovery.ExternalChangePrompt
import dev.icode.mobile.ui.screens.recovery.TwoTextsSheet

/**
 * What the backend asks the user to decide: switching away from unsaved files,
 * a draft left from the last session, saving a recovered draft over a newer
 * file, or a file changed on disk under unsaved edits.
 */
@Stable
internal class ICodeQuestions {
    var workspaceSwitch by mutableStateOf<ICodeEffect.ConfirmWorkspaceSwitch?>(null)
    /** One question at a time: restoring several drafts asks about each in turn. */
    var draftRecoveries by mutableStateOf<List<ICodeEffect.ConfirmDraftRecovery>>(emptyList())
    var recoveredOverwrite by mutableStateOf<ICodeEffect.ConfirmRecoveredOverwrite?>(null)
    var externalChange by mutableStateOf<String?>(null)

    val hasAny: Boolean
        get() = workspaceSwitch != null || draftRecoveries.isNotEmpty() || recoveredOverwrite != null || externalChange != null

    fun ask(effect: ICodeEffect.ConfirmWorkspaceSwitch) { workspaceSwitch = effect }

    fun ask(effect: ICodeEffect.ConfirmDraftRecovery) {
        draftRecoveries = draftRecoveries.filterNot { it.location == effect.location } + effect
    }

    fun ask(effect: ICodeEffect.ConfirmRecoveredOverwrite) { recoveredOverwrite = effect }

    fun ask(effect: ICodeEffect.ExternalChangeDetected) { externalChange = effect.location }
}

@Composable
internal fun rememberICodeQuestions(): ICodeQuestions = remember { ICodeQuestions() }

/** The question waiting, drawn over the current screen. */
@Composable
internal fun ICodeQuestionSheets(
    questions: ICodeQuestions,
    snapshot: ICodeSnapshot,
    gateway: ICodeGateway,
    current: Route,
    navigate: (Route) -> Unit,
) {
    questions.workspaceSwitch?.let { switch ->
        IcodeSaveDiscardSheet(
            title = "Switch workspace?",
            description = "${countOf(switch.dirtyCount, "file has", "files have")} unsaved changes.",
            onSave = {
                gateway.dispatch(ICodeIntent.ResolveWorkspaceSwitch(switch.location, switch.openTerminal, saveChanges = true, tool = switch.tool))
                questions.workspaceSwitch = null
            },
            onDiscard = {
                gateway.dispatch(ICodeIntent.ResolveWorkspaceSwitch(switch.location, switch.openTerminal, saveChanges = false, tool = switch.tool))
                questions.workspaceSwitch = null
            },
            onDismiss = { questions.workspaceSwitch = null },
        )
    }
    questions.draftRecoveries.firstOrNull()?.let { recovery ->
        val answered = { questions.draftRecoveries = questions.draftRecoveries.filterNot { it.location == recovery.location } }
        val held = rememberHeldAnswer(recovery.location)
        val restore = ICodeIntent.RestoreDraft(recovery.location)
        val discard = ICodeIntent.DiscardDraft(recovery.location)
        if (recovery.sourceChanged) {
            TwoTextsSheet(
                fileName = recovery.name,
                yoursDetail = "Draft from last time; saving asks first",
                fileDetail = "Changed outside iCode",
                onKeepYours = { held.answer(restore, answered) },
                onTakeFile = { held.answer(discard, answered) },
                onDismiss = answered,
                working = held.busy,
            )
        } else {
            IcodeConfirmSheet(
                title = "Recover ${recovery.name}?",
                confirmLabel = "Restore",
                onConfirm = { held.answer(restore, answered) },
                onDismiss = answered,
                confirmEnabled = !held.busy,
                confirmBusy = held.answering == restore,
                dismissEnabled = !held.busy,
            ) {
                Text("There is unsaved text from last time. Restore it, or keep the file as it is.", style = IcodeType.Body)
                DangerButton(
                    "Keep the File, Discard Mine",
                    onClick = { held.answer(discard, answered) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !held.busy,
                    busy = held.answering == discard,
                )
            }
        }
    }
    ExternalChangePrompt(
        asked = questions.externalChange,
        onAskedChange = { questions.externalChange = it },
        snapshot = snapshot,
        gateway = gateway,
        current = current,
        navigate = navigate,
    )
    questions.recoveredOverwrite?.let { overwrite ->
        val held = rememberHeldAnswer(overwrite.location)
        TwoTextsSheet(
            fileName = overwrite.name,
            yoursDetail = "Recovered draft, saves over newer file",
            fileDetail = "Newer version changed outside iCode",
            onKeepYours = { held.answer(ICodeIntent.ConfirmRecoveredOverwrite(overwrite.location)) { questions.recoveredOverwrite = null } },
            onTakeFile = { held.answer(ICodeIntent.ReloadFromDisk(overwrite.location)) { questions.recoveredOverwrite = null } },
            onDismiss = { questions.recoveredOverwrite = null },
            working = held.busy,
        )
    }
}
