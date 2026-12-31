package dev.icode.mobile.domain.setup

import dev.icode.mobile.domain.ByteSize
import dev.icode.mobile.domain.ICodeSnapshot
import dev.icode.mobile.domain.RuntimeInventory
import dev.icode.mobile.domain.RuntimeTool
import dev.icode.mobile.domain.RuntimeToolAction
import dev.icode.mobile.domain.RuntimeToolNode
import dev.icode.mobile.domain.RuntimeToolRules
import dev.icode.mobile.domain.RuntimeToolTree
import dev.icode.mobile.domain.RuntimeToolWork
import dev.icode.mobile.domain.RuntimeTools
import dev.icode.mobile.domain.RuntimeToolsState

/** How a tool stands: still to choose, asked for, at work, or here. */
enum class ToolStanding { Offered, Coming, Working, Here }

/** The runtime's tools as the setup lists them: a tool of its own each, and the NDK once, its newest version (docs/first-start-and-setup.md). */
object SetupTools {
    /** Every tool, how it stands beside it: what can be added first, then what is here or on its way. */
    fun of(snapshot: ICodeSnapshot): List<Pair<RuntimeToolNode, ToolStanding>> =
        RuntimeToolTree.sections().flatMap { it.nodes }.flatMap { node -> listOf(node) + (node as? RuntimeToolNode.Tool)?.children.orEmpty() }
            .map { it to standing(it, snapshot) }.sortedBy { (_, standing) -> standing != ToolStanding.Offered }

    /** The tools a run or a setup is about, each as it stands: its rows on Runtime Tools. */
    fun asked(snapshot: ICodeSnapshot): List<Pair<RuntimeTool, ToolStanding>> =
        RuntimeTools.all.filter { snapshot.runtimeTools.work?.includes(it) == true || it.id in wished(snapshot) }.map { it to standing(listOf(it), snapshot) }

    /** The run in hand, counted among all that was asked for: what was added while it installs has a run of its own after it. */
    fun work(snapshot: ICodeSnapshot): RuntimeToolWork? {
        val work = snapshot.runtimeTools.work ?: return null
        if (work.action != RuntimeToolAction.Install) return work
        val (here, coming) = RuntimeTools.all.filter { it.id in wished(snapshot) && !work.includes(it) }.partition(snapshot.runtimeTools::isInstalled)
        return work.copy(before = here.size, after = coming.size)
    }

    /** What adding [picked] brings: each tool with what it needs, less what is here or on its way. */
    fun toAdd(picked: Set<String>, snapshot: ICodeSnapshot): List<RuntimeTool> =
        RuntimeToolRules.plan(picked, snapshot.runtimeTools.installed ?: NOTHING).install.filter { standing(listOf(it), snapshot) == ToolStanding.Offered }

    /** A tool's line: what it is, and its download once that is measured. */
    fun words(node: RuntimeToolNode, tools: RuntimeToolsState): String =
        listOfNotNull(node.summary, size(listOf(toolsOf(node).first()), tools)).joinToString(" · ")

    fun size(added: List<RuntimeTool>, tools: RuntimeToolsState): String? =
        RuntimeToolRules.downloadBytes(added, tools.downloads)?.takeIf { it > 0 }?.let(ByteSize::format)

    /** How [tool] stands within the run that has it in hand. */
    fun within(work: RuntimeToolWork, tool: RuntimeTool): ToolStanding = when {
        tool.id in work.completedIds -> ToolStanding.Here
        tool.id == work.activeTool?.id -> ToolStanding.Working
        else -> ToolStanding.Coming
    }

    private fun standing(node: RuntimeToolNode, snapshot: ICodeSnapshot) = standing(toolsOf(node), snapshot)

    private fun standing(same: List<RuntimeTool>, snapshot: ICodeSnapshot): ToolStanding {
        val tools = snapshot.runtimeTools
        val work = tools.work
        return when {
            same.any(tools::isInstalled) -> ToolStanding.Here
            else -> same.firstNotNullOfOrNull { tool -> work?.takeIf { tools.installing(tool) != null }?.let { within(it, tool) } }
                ?: if (same.any { it.id in wished(snapshot) }) ToolStanding.Coming else ToolStanding.Offered
        }
    }

    private fun wished(snapshot: ICodeSnapshot): Set<String> = snapshot.setup.wishes.tools.orEmpty()

    private fun toolsOf(node: RuntimeToolNode): List<RuntimeTool> = when (node) {
        is RuntimeToolNode.Tool -> listOf(node.tool)
        is RuntimeToolNode.Family -> node.children.map { it.tool }
    }

    private val NOTHING = RuntimeInventory(emptySet())
}
