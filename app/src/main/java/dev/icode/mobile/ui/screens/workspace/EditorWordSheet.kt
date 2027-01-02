package dev.icode.mobile.ui.screens.workspace

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.ManageSearch
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.runtime.Composable
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeItemSheet
import dev.icode.mobile.designsystem.IcodeJob
import dev.icode.mobile.designsystem.IcodeMenuAction
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.domain.LanguageQuery

/** Actions on the word under the caret (design/v2/workspace/Editor Redesign.html). */
@Composable
internal fun EditorWordSheet(
    word: String,
    line: Int,
    readOnly: Boolean,
    offered: Set<String>,
    onAsk: (LanguageQuery) -> Unit,
    onFindInFile: () -> Unit,
    onFindInAllFiles: () -> Unit,
    onAskAssistant: () -> Unit,
    onOpenLanguageSettings: () -> Unit,
    onClose: () -> Unit,
) {
    val canDefine = LanguageQuery.Definition.capability in offered
    val canRefs = LanguageQuery.References.capability in offered
    val canRename = LanguageQuery.Rename.capability in offered && !readOnly
    val canFix = LanguageQuery.CodeActions.capability in offered && !readOnly
    val canHover = LanguageQuery.Hover.capability in offered
    val canSignature = LanguageQuery.Signature.capability in offered

    val tiles = listOf(
        IcodeMenuAction("Definition", Icons.AutoMirrored.Outlined.OpenInNew, { onAsk(LanguageQuery.Definition) }, enabled = canDefine),
        IcodeMenuAction("Uses", Icons.AutoMirrored.Outlined.FormatListBulleted, { onAsk(LanguageQuery.References) }, enabled = canRefs),
        IcodeMenuAction("Rename", Icons.Outlined.Edit, { onAsk(LanguageQuery.Rename) }, enabled = canRename),
        IcodeMenuAction("Fix", Icons.Outlined.Lightbulb, { onAsk(LanguageQuery.CodeActions) }, enabled = canFix),
    )
    val lines = buildList {
        if (canHover) add(IcodeMenuAction("What it is", Icons.Outlined.Info, { onClose(); onAsk(LanguageQuery.Hover) }, opensPage = true))
        if (canSignature) add(IcodeMenuAction("Its parameters", Icons.AutoMirrored.Outlined.FormatListBulleted, { onClose(); onAsk(LanguageQuery.Signature) }, opensPage = true))
        add(IcodeMenuAction("Find in this file", Icons.Outlined.Search, onFindInFile))
        add(IcodeMenuAction("Find in all files", Icons.AutoMirrored.Outlined.ManageSearch, onFindInAllFiles))
        add(IcodeMenuAction("Ask the Assistant", Icons.Outlined.AutoAwesome, onAskAssistant))
    }

    IcodeItemSheet(
        title = word,
        words = "Line ${line + 1}",
        tiles = tiles,
        lines = lines,
        onClose = onClose,
        held = if (offered.isEmpty()) {
            {
                IcodeJob(
                    icon = Icons.Outlined.Schedule,
                    title = "No help yet",
                    words = "Set up a language server",
                    fraction = 1f,
                    tone = IcodeTone.Warning,
                    opens = false,
                    end = {
                        IcodeButton("Set Up", { onClose(); onOpenLanguageSettings() }, mini = true)
                    },
                )
            }
        } else {
            null
        },
        lead = { KitIcon(Icons.Outlined.Code, IcodeColors.Accent) },
    )
}
