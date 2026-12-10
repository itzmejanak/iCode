package dev.icode.mobile.ui.screens.entry

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import dev.icode.mobile.designsystem.Divider
import dev.icode.mobile.designsystem.IcodeColors
import dev.icode.mobile.designsystem.IcodeSection
import dev.icode.mobile.designsystem.IcodeTickBranch
import dev.icode.mobile.designsystem.IcodeTickRow
import dev.icode.mobile.designsystem.IcodeType
import dev.icode.mobile.domain.RuntimeToolNode
import dev.icode.mobile.domain.RuntimeToolRules
import dev.icode.mobile.domain.RuntimeToolTick
import dev.icode.mobile.domain.RuntimeToolTree
import dev.icode.mobile.domain.RuntimeToolsState

/**
 * Select Tools / Runtime Tools tree rendered as clean flat hairline rows (no boxed cards).
 */
@Composable
internal fun ToolList(
    tools: RuntimeToolsState,
    choice: Set<String>,
    open: Set<String>,
    onChoice: (Set<String>) -> Unit,
    onOpen: (Set<String>) -> Unit,
) {
    val sections = remember { RuntimeToolTree.sections() }
    sections.forEach { section ->
        IcodeSection(section.title) {
            Column(Modifier.fillMaxWidth()) {
                Divider()
                section.nodes.forEach { node ->
                    ToolNode(node, tools, choice, open, onChoice, onOpen)
                    Divider()
                }
            }
        }
    }
}

@Composable
private fun ToolNode(
    node: RuntimeToolNode,
    tools: RuntimeToolsState,
    choice: Set<String>,
    open: Set<String>,
    onChoice: (Set<String>) -> Unit,
    onOpen: (Set<String>) -> Unit,
) {
    val tick = RuntimeToolTree.tick(node, choice)
    val status = (node as? RuntimeToolNode.Tool)?.let { RuntimeToolRules.status(it.tool, tick == RuntimeToolTick.On, tools) }
    val opened = node.id in open
    IcodeTickRow(
        state = when (tick) {
            RuntimeToolTick.Off -> ToggleableState.Off
            RuntimeToolTick.Partly -> ToggleableState.Indeterminate
            RuntimeToolTick.On -> ToggleableState.On
        },
        onTick = { onChoice(RuntimeToolTree.toggle(choice, node)) },
        name = node.name,
        open = opened.takeIf { node.children.isNotEmpty() },
        onOpen = { onOpen(if (opened) open - node.id else open + node.id) },
        trailing = status?.let { { Text(label(it), style = IcodeType.MonoSmall.copy(color = color(it))) } },
    ) {
        Text(node.title, Modifier.clearAndSetSemantics { text = AnnotatedString(node.name) }, style = IcodeType.Body)
        Text(
            node.summary,
            style = IcodeType.Caption,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = buildList {
            if (node.needs.isNotEmpty()) add("Needs ${spoken(node.needs.map { it.name })}")
            if (node.children.isNotEmpty() && !opened) {
                val ticked = RuntimeToolTree.tickedBeneath(node, choice)
                add(if (ticked == 0) "${node.children.size} add-ons" else "$ticked selected")
            }
        }
        if (meta.isNotEmpty()) {
            Text(
                meta.joinToString(" · "),
                style = IcodeType.MonoSmall.copy(color = IcodeColors.TextMuted),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (node.children.isNotEmpty()) {
        AnimatedVisibility(opened) {
            IcodeTickBranch { node.children.forEach { ToolNode(it, tools, choice, open, onChoice, onOpen) } }
        }
    }
}
