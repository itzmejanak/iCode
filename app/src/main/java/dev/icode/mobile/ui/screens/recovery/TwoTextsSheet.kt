package dev.icode.mobile.ui.screens.recovery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.IcodeAskList
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeOption
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.KitIcon

/**
 * Unified two-texts choice sheet (design/v2/workspace/Editor Redesign.html): used for external
 * changes, leftover drafts after a restart, and recovered drafts over a newer disk file.
 * Nothing is written until the user chooses.
 */
@Composable
fun TwoTextsSheet(
    fileName: String,
    yoursDetail: String,
    fileDetail: String,
    onKeepYours: () -> Unit,
    onTakeFile: () -> Unit,
    onDismiss: () -> Unit,
    onCompare: (() -> Unit)? = null,
    working: Boolean = false,
) {
    var mine by rememberSaveable(fileName, yoursDetail, fileDetail) { mutableStateOf(true) }
    IcodeAskSheet(
        title = "Which text stays?",
        words = fileName,
        onClose = { if (!working) onDismiss() },
        tone = IcodeTone.Warning,
        face = { KitIcon(Icons.Outlined.Description, IcodeColors.Amber) },
    ) {
        IcodeAskList {
            IcodeOption(
                title = "What you wrote",
                words = yoursDetail,
                chosen = mine,
                onClick = { if (!working) mine = true },
            )
            IcodeOption(
                title = "The file as it is",
                words = fileDetail,
                chosen = !mine,
                onClick = { if (!working) mine = false },
            )
        }
        Text("The other one is gone then.", style = IcodeType.Caption.copy(color = IcodeColors.TextSecondary))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
            if (onCompare != null) {
                IcodeButton("Compare", onCompare, Modifier.weight(1f), tone = ButtonTone.Other, enabled = !working)
            }
            IcodeButton(
                text = if (mine) "Keep Yours" else "Take the File",
                onClick = if (mine) onKeepYours else onTakeFile,
                modifier = Modifier.weight(1f),
                enabled = !working,
                busy = working,
            )
        }
    }
}
