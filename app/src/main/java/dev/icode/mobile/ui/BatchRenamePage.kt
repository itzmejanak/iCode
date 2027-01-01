package dev.icode.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.icode.mobile.designsystem.IcodeAskList
import dev.icode.mobile.designsystem.IcodeAskSheet
import dev.icode.mobile.designsystem.IcodeButton
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeField
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeOutcome
import dev.icode.mobile.designsystem.IcodeRowsLabel
import dev.icode.mobile.designsystem.IcodeSegments
import dev.icode.mobile.designsystem.IcodeSwitchRow
import dev.icode.mobile.designsystem.IcodeTone
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.domain.FilesIntent
import dev.icode.mobile.domain.files.BatchRename
import dev.icode.mobile.domain.files.RenamePreview
import dev.icode.mobile.domain.files.RenameRule
import dev.icode.mobile.domain.files.RenameSource

/** The rules batch rename offers (docs/workspaces-and-files.md), as its segmented control names them. */
private enum class RuleKind(val label: String) { Number("Number"), Replace("Replace"), Add("Add"), Extension("Ending") }

/**
 * Rename for many: one rule, chosen by the segmented control, and its fields; then each old
 * name over its new one, with why a new name cannot be. Rename is offered once something changes and
 * nothing is refused; it is one step to undo.
 */
@Composable
internal fun BatchRenamePage(targets: List<ActionTarget>, folder: SheetFolder, onBack: (() -> Unit)?, onClose: () -> Unit) {
    val gateway = LocalICodeGateway.current
    val key = targets.map { it.location }
    var kind by rememberSaveable(key) { mutableStateOf(RuleKind.Number) }
    var find by rememberSaveable(key) { mutableStateOf("") }
    var replacement by rememberSaveable(key) { mutableStateOf("") }
    var matchCase by rememberSaveable(key) { mutableStateOf(false) }
    var added by rememberSaveable(key) { mutableStateOf("") }
    var atStart by rememberSaveable(key) { mutableStateOf(true) }
    var name by rememberSaveable(key) { mutableStateOf("") }
    var start by rememberSaveable(key) { mutableStateOf("1") }
    var extension by rememberSaveable(key) { mutableStateOf("") }
    val rule = when (kind) {
        RuleKind.Replace -> RenameRule.Replace(find, replacement, matchCase)
        RuleKind.Add -> RenameRule.Add(added, atStart)
        RuleKind.Number -> RenameRule.Number(name, start.toIntOrNull() ?: 1)
        RuleKind.Extension -> RenameRule.Extension(extension)
    }
    val sources = targets.map { RenameSource(it.location, it.name, it.folder) }
    val previews = BatchRename.preview(sources, rule, folder.names - sources.map { it.name }.toSet(), folder.ignoreCase)
    IcodeAskSheet(
        title = "Rename ${targets.size}",
        words = "Nothing changes until you tap Rename",
        onClose = onBack ?: onClose,
        face = { KitIcon(Icons.Outlined.Edit, IcodeColors.TextSecondary) },
        tall = true,
    ) {
        IcodeSegments(RuleKind.entries, kind, RuleKind::label) { kind = it }
        IcodeAskList(Modifier.weight(1f)) {
            when (kind) {
                RuleKind.Replace -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(IcodeKit.RowGap)) {
                        IcodeField("Find", find, { find = it }, Modifier.weight(1f), placeholder = "IMG", literal = true)
                        IcodeField("Becomes", replacement, { replacement = it }, Modifier.weight(1f), placeholder = "Trip", literal = true)
                    }
                    IcodeSwitchRow("Match case", matchCase, card = true) { matchCase = it }
                }
                RuleKind.Add -> {
                    IcodeSegments(listOf(true, false), atStart, { if (it) BEFORE else AFTER }) { atStart = it }
                    IcodeField(if (atStart) BEFORE else AFTER, added, { added = it }, placeholder = "2026-", literal = true)
                }
                RuleKind.Number -> {
                    IcodeField("Name", name, { name = it }, placeholder = "Photo")
                    IcodeField("Start at", start, { start = it.filter(Char::isDigit) })
                }
                RuleKind.Extension -> IcodeField("Ending", extension, { extension = it }, placeholder = "Left blank, it goes", literal = true)
            }
            IcodeRowsLabel("Then", first = true)
            previews.forEach { PreviewLines(it) }
        }
        IcodeButton(
            "Rename",
            {
                gateway.dispatch(FilesIntent.RenameMany(key, rule))
                onClose()
            },
            Modifier.fillMaxWidth(),
            enabled = BatchRename.ready(previews),
        )
    }
}

/** One item: the name it takes over the one it has, or why it cannot take it. */
@Composable
private fun PreviewLines(preview: RenamePreview) = IcodeOutcome(
    title = preview.to,
    words = preview.problem ?: preview.from,
    tone = if (preview.problem != null) IcodeTone.Error else IcodeTone.Neutral,
    muted = !preview.changes,
)

private const val BEFORE = "Before the name"
private const val AFTER = "After the name"
