package dev.icode.mobile.ui.screens.workspace

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lightbulb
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
import dev.icode.mobile.designsystem.IcodeChoice
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeField
import dev.icode.mobile.designsystem.IcodeFileLine
import dev.icode.mobile.designsystem.IcodeKit
import dev.icode.mobile.designsystem.IcodeLoadingLine
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.KitIcon
import dev.icode.mobile.domain.EditorIntelligenceRules
import dev.icode.mobile.domain.LanguageFeatureIntent
import dev.icode.mobile.domain.LanguagePlace
import dev.icode.mobile.domain.LanguageQuery
import dev.icode.mobile.domain.LanguageResult
import dev.icode.mobile.domain.QuickOpenRules
import dev.icode.mobile.ui.FileTypeIcon
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.markdown.MarkdownAnswer
import dev.icode.mobile.ui.parentName

/**
 * A language server's answer over the editor (design/v2/workspace/Editor Redesign.html), drawn on
 * the v2 ask sheet kit with grouped places, validated rename, Quick Fix actions, and Assistant fallback.
 */
@Composable
internal fun LanguageResultSheet(
    result: LanguageResult,
    onJumpToPlace: (LanguagePlace) -> Unit,
    onAskAssistant: () -> Unit,
    onOpenLanguageSettings: () -> Unit,
) {
    val gateway = LocalICodeGateway.current
    val root = LocalICodeSnapshot.current.activeWorkspaceLocation
    val close = { gateway.dispatch(LanguageFeatureIntent.CloseResult) }
    val icon = when (result) {
        is LanguageResult.Actions -> Icons.Outlined.Lightbulb
        is LanguageResult.Rename -> Icons.Outlined.Edit
        else -> Icons.Outlined.Code
    }
    IcodeAskSheet(
        title = result.title,
        words = when (result) {
            is LanguageResult.Places -> "${result.places.size} places"
            is LanguageResult.Rename -> "Everywhere it is used, in all files"
            else -> ""
        },
        onClose = close,
        face = { KitIcon(icon, IcodeColors.Accent) },
    ) {
        when (result) {
            is LanguageResult.Asking -> {
                IcodeLoadingLine("Asking the language server…")
                IcodeButton("Stop", close, Modifier.fillMaxWidth(), tone = ButtonTone.Other)
            }
            is LanguageResult.Failed -> {
                Text(result.words, style = IcodeType.Body.copy(color = IcodeColors.TextSecondary))
                IcodeButton("Its settings", { close(); onOpenLanguageSettings() }, Modifier.fillMaxWidth(), tone = ButtonTone.Other)
            }
            is LanguageResult.Text -> {
                IcodeAskList { MarkdownAnswer(result.text, streaming = false, place = null) }
                IcodeButton("Done", close, Modifier.fillMaxWidth(), tone = ButtonTone.Other)
            }
            is LanguageResult.Places -> {
                IcodeAskList {
                    result.places.groupBy { it.file }.forEach { (file, items) ->
                        val name = file.substringAfterLast('/')
                        IcodeFileLine(
                            name = name,
                            sub = QuickOpenRules.relativeFolder(items.first().location, root),
                            end = {
                                Text(items.size.toString(), Modifier.padding(end = IcodeKit.Edge), style = IcodeType.Small.copy(color = IcodeColors.TextMuted))
                            },
                            onClick = { items.firstOrNull()?.takeIf { it.location.isNotEmpty() }?.let { close(); onJumpToPlace(it) } },
                        ) { FileTypeIcon(name, folder = false, parent = parentName(file)) }
                        items.forEach { place ->
                            val ln = place.range.start.line + 1
                            IcodeFileLine(
                                name = place.preview.ifBlank { file },
                                depth = 1,
                                weak = place.location.isEmpty(),
                                end = {
                                    Text("Ln $ln", Modifier.padding(end = IcodeKit.Edge), style = IcodeType.Small.copy(color = IcodeColors.TextMuted))
                                },
                                onClick = { if (place.location.isNotEmpty()) { close(); onJumpToPlace(place) } },
                            ) { KitIcon(Icons.Outlined.Code, IcodeColors.TextSecondary) }
                        }
                    }
                }
            }
            is LanguageResult.Actions -> {
                IcodeAskList {
                    result.actions.forEachIndexed { index, action ->
                        IcodeChoice(
                            icon = if (action.preferred) Icons.Outlined.Check else Icons.Outlined.Lightbulb,
                            title = action.title,
                            words = action.disabled ?: action.kind.orEmpty(),
                            onClick = if (action.disabled == null) ({ gateway.dispatch(LanguageFeatureIntent.RunAction(index)) }) else null,
                        )
                    }
                    IcodeChoice(Icons.Outlined.AutoAwesome, "Ask the Assistant", "", onClick = { close(); onAskAssistant() })
                }
            }
            is LanguageResult.Rename -> RenameFields(result)
        }
    }
}

@Composable
private fun RenameFields(result: LanguageResult.Rename) {
    val gateway = LocalICodeGateway.current
    var name by rememberSaveable(result.location, result.position) { mutableStateOf(result.current) }
    val valid = EditorIntelligenceRules.isValidRenameIdentifier(name)
    val wrong = "Only letters, numbers, _ and $".takeIf { name.isNotEmpty() && !valid }
    IcodeField("New name", name, { name = it }, wrong = wrong, literal = true)
    IcodeButton(
        "Rename",
        onClick = { gateway.dispatch(LanguageFeatureIntent.Ask(LanguageQuery.Rename, result.location, result.position, name.trim())) },
        modifier = Modifier.fillMaxWidth(),
        enabled = valid && name.trim() != result.current,
    )
}
