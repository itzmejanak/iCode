package dev.icode.mobile.ui.screens.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatAlignLeft
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.automirrored.outlined.ViewSidebar
import androidx.compose.material.icons.automirrored.outlined.WrapText
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.HighlightOff
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.ButtonTone
import dev.icode.mobile.designsystem.Chevron
import dev.icode.mobile.designsystem.IcodeAskList
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeChoice
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeIcons
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeSizes
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeSwitch
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.domain.Diagnostic
import dev.icode.mobile.domain.OpenDocument
import dev.icode.mobile.domain.QuickOpenRules
import dev.icode.mobile.domain.Severity
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.SheetIcon
import dev.icode.mobile.ui.copyText

/** Active tab actions sheet (design/v2/workspace/Editor Redesign.html). */
@Composable
internal fun TabSheet(
    document: OpenDocument,
    documents: List<OpenDocument>,
    onSave: () -> Unit,
    onCloseTab: () -> Unit,
    onCloseOthers: () -> Unit,
    onCloseSaved: () -> Unit,
    onShowInExplorer: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val gateway = LocalICodeGateway.current
    val state = LocalICodeSnapshot.current
    val folder = QuickOpenRules.relativeFolder(document.location, state.activeWorkspaceLocation).ifEmpty { state.activeWorkspace }
    val status = if (document.dirty) "not saved yet" else "saved"
    IcodeAskSheet(
        title = document.name,
        words = "$folder, $status",
        onClose = onDismiss,
        tone = if (document.dirty) IcodeTone.Warning else IcodeTone.Neutral,
        face = { SheetIcon(document.name, folder = false, document.location) },
    ) {
        IcodeAskList {
            if (document.dirty && !document.readOnly) {
                IcodeChoice(Icons.Outlined.Save, "Save", "", onClick = { onDismiss(); onSave() })
            }
            IcodeChoice(Icons.Outlined.Close, "Close", "", onClick = { onDismiss(); onCloseTab() })
            if (documents.size > 1) {
                IcodeChoice(Icons.Outlined.Close, "Close the others", "", onClick = { onDismiss(); onCloseOthers() })
                IcodeChoice(Icons.Outlined.Close, "Close all that is saved", "", onClick = { onDismiss(); onCloseSaved() })
            }
            IcodeChoice(Icons.Outlined.Folder, "Show in the Explorer", "", onClick = { onDismiss(); onShowInExplorer() }, end = { Chevron() })
            IcodeChoice(Icons.Outlined.Link, "Copy the path", "", onClick = {
                copyText(context, "Path", state.runtimePathOf(document.location), "Path copied", gateway::dispatch)
                onDismiss()
            })
        }
    }
}

/** Editor top-right `⋮` sheet (design/v2/workspace/Editor Redesign.html). */
@Composable
internal fun EditorFileMenuSheet(
    document: OpenDocument,
    word: String,
    changeCount: Int,
    canFormat: Boolean,
    wordWrap: Boolean,
    layoutSummary: String,
    onFindFile: () -> Unit,
    onGoSymbol: () -> Unit,
    onGoLine: () -> Unit,
    onWordActions: () -> Unit,
    onShowChanges: () -> Unit,
    onFormat: () -> Unit,
    onToggleWrap: (Boolean) -> Unit,
    onNewFile: () -> Unit,
    onOpenLayout: () -> Unit,
    onOpenEditorSettings: () -> Unit,
    onAllCommands: () -> Unit,
    onClose: () -> Unit,
) {
    val lineCount = document.text.count { it == '\n' } + 1
    IcodeAskSheet(
        title = document.name,
        words = "$lineCount lines",
        onClose = onClose,
        face = { SheetIcon(document.name, folder = false, document.location) },
    ) {
        IcodeAskList {
            IcodeChoice(Icons.Outlined.Search, "Find a file", "", onClick = { onClose(); onFindFile() }, end = { Chevron() })
            IcodeChoice(Icons.Outlined.Code, "Go to a symbol", "", onClick = { onClose(); onGoSymbol() }, end = { Chevron() })
            IcodeChoice(Icons.Outlined.Tag, "Go to a line", "", onClick = { onClose(); onGoLine() }, end = { Chevron() })
            if (word.isNotBlank()) {
                IcodeChoice(Icons.Outlined.AutoAwesome, "Word: $word", "", onClick = { onClose(); onWordActions() }, end = { Chevron() })
            }
            if (changeCount > 0) {
                IcodeChoice(IcodeIcons.Branch, "Changes in this file", "$changeCount", onClick = { onClose(); onShowChanges() }, end = { Chevron() })
            }
            if (canFormat && !document.readOnly) {
                IcodeChoice(Icons.AutoMirrored.Outlined.FormatAlignLeft, "Format the file", "", onClick = { onClose(); onFormat() })
            }
            IcodeChoice(Icons.AutoMirrored.Outlined.WrapText, "Wrap long lines", "") {
                IcodeSwitch(wordWrap) { onToggleWrap(it) }
            }
            IcodeChoice(Icons.AutoMirrored.Outlined.NoteAdd, "New File", "", onClick = { onClose(); onNewFile() })
            IcodeChoice(Icons.AutoMirrored.Outlined.ViewSidebar, "Layout", layoutSummary, onClick = { onClose(); onOpenLayout() }, end = { Chevron() })
            IcodeChoice(Icons.Outlined.Settings, "Editor settings", "", onClick = { onClose(); onOpenEditorSettings() }, end = { Chevron() })
            IcodeChoice(Icons.Outlined.Terminal, "All commands", "", onClick = { onClose(); onAllCommands() }, end = { Chevron() })
        }
    }
}

/** Confirmation sheet when closing dirty tab(s) (design/v2/workspace/Editor Redesign.html). */
@Composable
internal fun CloseUnsavedSheet(
    title: String,
    words: String,
    onSaveAndClose: () -> Unit,
    onDiscardAndClose: () -> Unit,
    onDismiss: () -> Unit,
) {
    IcodeAskSheet(
        title = title,
        words = words,
        onClose = onDismiss,
        tone = IcodeTone.Warning,
        face = { KitIcon(Icons.Outlined.Save, IcodeColors.Amber) },
    ) {
        IcodeButton("Save and Close", onSaveAndClose, Modifier.fillMaxWidth())
        IcodeButton("Close without Saving", onDiscardAndClose, Modifier.fillMaxWidth(), tone = ButtonTone.Remove)
    }
}

/** Inline problem bar above status bar / keyboard when caret is on a line with a diagnostic. */
@Composable
internal fun EditorLineProblemBar(
    diagnostic: Diagnostic,
    hasQuickFix: Boolean,
    onQuickFix: () -> Unit,
    onAskAssistant: () -> Unit,
) {
    val error = diagnostic.severity == Severity.Error
    val icon = if (error) Icons.Outlined.HighlightOff else Icons.Outlined.WarningAmber
    val tint = if (error) IcodeColors.Error else IcodeColors.Amber
    Column(
        Modifier.fillMaxWidth().background(IcodeColors.SurfaceTrack).padding(horizontal = IcodeKit.Edge, vertical = IcodeSpacing.Space2),
        verticalArrangement = Arrangement.spacedBy(IcodeSpacing.Space1),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(IcodeSizes.IconMd))
            Text(
                diagnostic.message,
                Modifier.weight(1f),
                style = IcodeType.Caption.copy(color = IcodeColors.TextPrimary),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(IcodeSpacing.Space2)) {
            if (hasQuickFix) IcodeButton("Quick Fix", onQuickFix, tone = ButtonTone.Other, mini = true)
            IcodeButton("Ask the Assistant", onAskAssistant, tone = ButtonTone.Quiet, mini = true)
        }
    }
}
