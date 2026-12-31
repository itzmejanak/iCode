package dev.icode.mobile.ui.screens.tools

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import dev.icode.mobile.designsystem.IcodeBottomSheet
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSpacing
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.designsystem.SecondaryButton
import dev.icode.mobile.domain.AssistantEntry
import dev.icode.mobile.domain.AssistantRules
import dev.icode.mobile.domain.markdown.MarkdownPlace
import dev.icode.mobile.ui.LocalICodeGateway
import dev.icode.mobile.ui.LocalICodeSnapshot
import dev.icode.mobile.ui.copyText
import dev.icode.mobile.ui.markdown.MarkdownAnswer

/**
 * What the model thought before it answered, as its provider sent it: one quiet line —
 * "Reasoning · 1.2k words" — so the answer stays what the page leads with. Once the reply is
 * recorded the line [onOpen]s the thinking in a sheet (docs/assistant-and-mcp.md); while
 * it is still being written it shows under the line, smaller and muted beside a rule, to be watched.
 * Both views draw its Markdown rather than its raw markers.
 */
@Composable
internal fun AssistantReasoningRow(entry: AssistantEntry.Reasoning, onOpen: () -> Unit) {
    val words = remember(entry.text) { wordCount(entry.text) }
    Column {
        AssistantOpenRow(
            icon = Icons.Outlined.Psychology,
            tint = IcodeColors.Accent,
            label = "Reasoning",
            status = null,
            onOpen = onOpen.takeIf { !entry.live },
            detail = "· $words",
        )
        if (entry.live) {
            val rule = IcodeColors.Outline
            Box(
                Modifier.fillMaxWidth().padding(bottom = IcodeSpacing.Space1).drawBehind {
                    drawRect(rule, size = Size(IcodeSpacing.Micro.toPx(), size.height))
                },
            ) {
                MarkdownAnswer(
                    text = entry.text,
                    streaming = true,
                    place = MarkdownPlace.ofAnswer(LocalICodeSnapshot.current.assistant.workspace),
                    modifier = Modifier.padding(start = IcodeSpacing.Space3),
                    selectable = false,
                    style = IcodeType.Caption,
                    muted = true,
                )
            }
        }
    }
}

/** The recorded thinking, with its Markdown drawn as in an answer and all of it copied as written. */
@Composable
internal fun AssistantReasoningSheet(entry: AssistantEntry.Reasoning, workspace: String?, modifier: Modifier, onClose: () -> Unit) {
    val context = LocalContext.current
    val gateway = LocalICodeGateway.current
    IcodeBottomSheet(
        title = "Reasoning",
        onClose = onClose,
        modifier = modifier,
        subtitle = wordCount(entry.text),
        footer = { SecondaryButton("Copy All", { copyText(context, "Reasoning", entry.text, "Copied", gateway::dispatch) }, Modifier.fillMaxWidth()) },
    ) {
        MarkdownAnswer(entry.text, streaming = false, place = MarkdownPlace.ofAnswer(workspace))
    }
}

/** "1 word", "1.2k words": how long a thought is. */
internal fun wordCount(text: String): String {
    val words = text.split(WHITESPACE).count { it.isNotEmpty() }
    return if (words == 1) "1 word" else "${AssistantRules.tokenCount(words.toLong())} words"
}

private val WHITESPACE = Regex("\\s+")
