package dev.icode.mobile.data.agents

import dev.icode.mobile.data.assistant.AssistantTool
import dev.icode.mobile.data.assistant.tools.PhoneSummaries
import dev.icode.mobile.domain.AgentInstallJob
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantToolName
import dev.icode.mobile.domain.LineChanges
import dev.icode.mobile.domain.plainCommand
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.json.JSONObject

/**
 * Shared parsing utilities used by all four coding-agent drivers and install polling:
 * normalizes relative file paths, builds concise human step summaries, computes `+added/-removed`
 * [LineChanges] from patches/edits, and extracts liquid-card progress phases from CLI logs.
 */
internal object AgentEventParser {
    private const val MAX_LOG_LINES = 60
    private val PERCENT_RE = Regex("(\\d{1,3}(?:\\.\\d+)?)%")
    private val MB_RATIO_RE = Regex("(\\d+)\\s*/\\s*(\\d+)\\s*MB", RegexOption.IGNORE_CASE)
    private val FILE_KEYS = listOf("file_path", "path", "filePath", "file", "notebook_path", "AbsolutePath", "TargetFile")
    private val FAILED_TOOL_STATUSES = setOf("failed", "error", "declined", "cancelled", "canceled", "rejected", "aborted", "interrupted")
    private val STOPPED_TOOL_STATUSES = setOf("cancelled", "canceled", "aborted", "interrupted")
    private val SUCCESS_TOOL_STATUSES = setOf("completed", "done", "succeeded", "success")

    fun isFailedToolStatus(status: String?): Boolean = status?.lowercase() in FAILED_TOOL_STATUSES
    /** Among the failed ones, those a stop cut short. */
    fun isStoppedToolStatus(status: String?): Boolean = status?.lowercase() in STOPPED_TOOL_STATUSES
    fun isTerminalToolStatus(status: String?): Boolean { val s = status?.lowercase() ?: return false; return s in SUCCESS_TOOL_STATUSES || s in FAILED_TOOL_STATUSES }

    /** Extracts a shell command line from string or argv-array `command` / `cmd` fields. */
    fun extractCommand(input: JsonObject?): String? {
        if (input == null) return null
        val keys = listOf("command", "cmd", "CommandLine")
        val listed = keys.map { key -> input.arr(key)?.mapNotNull { (it as? JsonPrimitive)?.content }?.joinToString(" ") }
        return (keys.map { input.str(it) } + listed).firstOrNull { !it.isNullOrBlank() }
    }

    /** Maps an absolute guest [rawPath] under [cwd] into a workspace-relative path for editor jumps. */
    fun relativeFile(rawPath: String?, cwd: String): String? {
        val cleaned = rawPath?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val normCwd = cwd.trimEnd('/')
        val normPath = cleaned.replace('\\', '/')
        return when {
            normCwd.isNotEmpty() && normPath.startsWith("$normCwd/") -> normPath.removePrefix("$normCwd/")
            normPath == normCwd -> null
            normPath.startsWith("./") -> normPath.removePrefix("./")
            !normPath.startsWith("/") -> normPath
            else -> null
        }
    }

    private val ICODE_EXEC_RE = Regex("""tools\.icode\.([A-Za-z0-9_]+)\s*\(([^)]*)\)""")

    /** Unwraps harness-specific MCP tool envelopes (`mcpToolCall`, `mcp__server__tool`, `icode.*`, OpenCode `execute`). */
    fun normalizeToolName(rawTool: String, input: JsonObject?): String {
        if (rawTool == "mcpToolCall") return input?.str("tool")?.takeIf { it.isNotBlank() } ?: rawTool
        if (rawTool.startsWith("mcp__")) {
            val parts = rawTool.split("__")
            if (parts.size >= 3) return parts.drop(2).joinToString("__")
        }
        if (rawTool.startsWith("icode.") || rawTool.startsWith("icode:")) return rawTool.substring(6)
        if (rawTool == "execute") {
            val matches = ICODE_EXEC_RE.findAll(input?.str("code").orEmpty()).toList()
            if (matches.size == 1) return matches.single().groupValues[1]
        }
        return rawTool
    }

    /** Returns the unwrapped tool arguments object for MCP envelopes and single-call OpenCode `execute` wrappers. */
    fun unwrapToolInput(rawTool: String, input: JsonObject?): JsonObject? {
        if (rawTool == "mcpToolCall") return input?.obj("arguments") ?: input
        if (rawTool == "execute") {
            val matches = ICODE_EXEC_RE.findAll(input?.str("code").orEmpty()).toList()
            if (matches.size == 1) {
                val rawArg = matches.single().groupValues[2].trim()
                if (rawArg.startsWith("{") && rawArg.endsWith("}")) {
                    return runCatching { AgentdJson.parseObject(JSONObject(rawArg).toString()) }.getOrNull() ?: input
                }
            }
        }
        return input
    }

    /** Returns a clean user-facing label using the backend [AssistantTool.summary] as the single source of truth. */
    fun humanToolStep(rawTool: String, input: JsonObject? = null, toolLookup: (String) -> AssistantTool? = { null }): String {
        val tool = normalizeToolName(rawTool, input)
        val args = unwrapToolInput(rawTool, input)
        toolLookup(tool)?.let { backendTool ->
            val summary = runCatching { backendTool.summary(JSONObject(args?.toString() ?: "{}")) }.getOrNull()
            if (!summary.isNullOrBlank()) return summary
        }
        if (tool.startsWith("phone_")) {
            return when (tool) {
                "phone_screen", "phone_see" -> "Read the screen"
                "phone_look" -> "Look at the screen"
                "phone_hand_over" -> "Hand over to you"
                "phone_done" -> "Finish on the phone"
                else -> PhoneSummaries.of(tool, JSONObject(args?.toString() ?: "{}"), null)
            }
        }
        if (rawTool == "mcpToolCall") {
            val server = input?.str("server")?.takeIf { it.isNotBlank() }
            if (server != null && tool != rawTool) return "$server · $tool"
        }
        return tool
    }

    /** Extracts human-readable output from Codex/MCP tool completion payloads. */
    fun extractMcpToolOutput(item: JsonObject): String {
        val contentText = item.obj("result")?.arr("content")
            ?.mapNotNull { it.asObj()?.str("text") }
            ?.filter { it.isNotBlank() }
            ?.joinToString("\n")
            ?.takeIf { it.isNotBlank() }
        if (contentText != null) return contentText
        return item.obj("error")?.str("message")
            ?: item.str("aggregatedOutput")
            ?: item.str("output")
            ?: item.str("status").orEmpty()
    }

    /** Reports whether a Codex/MCP completion payload represents failure or cancellation. */
    fun isMcpToolFailed(item: JsonObject): Boolean =
        isFailedToolStatus(item.str("status")) || item.obj("error") != null || !item.str("error").isNullOrBlank() ||
            item.obj("result")?.bool("isError") == true || item.bool("isError") == true || item.bool("is_error") == true ||
            (item.int("exitCode")?.let { it != 0 } == true)

    /** Extracts a structured [AssistantCall] delegating kind and summary to [toolLookup] when present. */
    fun buildToolCall(
        id: String,
        tool: String,
        input: JsonObject?,
        cwd: String,
        explicitCommand: String? = null,
        toolLookup: (String) -> AssistantTool? = { null },
        /** What it does, where the agent says so itself. */
        saidKind: AssistantToolKind? = null,
    ): AssistantCall {
        val normTool = normalizeToolName(tool, input)
        val normInput = unwrapToolInput(tool, input)
        val rawPath = normInput?.let { given -> FILE_KEYS.firstNotNullOfOrNull { given.str(it) } }
            ?: normInput?.arr("changes")?.firstOrNull()?.asObj()?.str("path")
        val relFile = relativeFile(rawPath, cwd)
        val command = explicitCommand?.takeIf { it.isNotBlank() } ?: extractCommand(normInput)
        val backendTool = toolLookup(normTool)
        if (backendTool != null) {
            fun <T> said(what: AssistantTool.(JSONObject) -> T): T? = runCatching { backendTool.what(JSONObject(normInput?.toString() ?: "{}")) }.getOrNull()
            val summary = said { summary(it) }?.takeIf { it.isNotBlank() } ?: normTool
            return AssistantCall(id, normTool, normInput?.toString().orEmpty(), summary, said { kindOf(it) } ?: backendTool.kind, relFile, command, said { handsOn(it)?.tool?.name })
        }
        val lowered = normTool.lowercase()
        val known = AssistantToolName.canonical(normTool)
        val isPhone = normTool.startsWith("phone_")
        val isMcpEnvelope = isPhone || tool == "mcpToolCall" || tool.startsWith("mcp__") || (tool == "execute" && normTool != "execute")
        val kind = when {
            isPhone -> AssistantToolKind.Read
            saidKind != null -> saidKind
            known == AssistantToolName.RunCommand -> AssistantToolKind.Command
            known == AssistantToolName.EditFile || known == AssistantToolName.WriteFile -> AssistantToolKind.Change
            known != null -> AssistantToolKind.Read
            command != null || "bash" in lowered || "shell" in lowered || "exec" in lowered -> AssistantToolKind.Command
            "edit" in lowered || "replace" in lowered || "write" in lowered || "patch" in lowered || "delete" in lowered -> AssistantToolKind.Change
            else -> AssistantToolKind.Read
        }
        val summary = when {
            isPhone -> humanToolStep(tool, input)
            isMcpEnvelope && relFile == null && command == null -> humanToolStep(tool, input)
            kind == AssistantToolKind.Command -> command?.let(::plainCommand)?.lineSequence()?.firstOrNull()?.trim()?.take(64)?.let { "Run $it" } ?: "Run command"
            kind == AssistantToolKind.Change -> {
                val verb = if ("delete" in lowered) "Delete" else if ("write" in lowered || "create" in lowered) "Write" else "Edit"
                relFile?.let { "$verb $it" } ?: known?.title ?: normTool
            }
            else -> relFile?.let { "Read $it" } ?: known?.title ?: normTool
        }
        return AssistantCall(id, normTool, normInput?.toString().orEmpty(), summary, kind, relFile, command.takeIf { kind == AssistantToolKind.Command })
    }

    /** Computes `+added / -removed` line counts from structured patches, Codex changes, edit args, or unified diffs. */
    fun extractLineChanges(input: JsonObject?, result: String = "", structuredPatch: JsonArray? = null): LineChanges? {
        structuredPatch?.flatMap { it.asObj()?.arr("lines").orEmpty() }?.let { lines -> marked(lines.asSequence().map { it.toString().trim('"') }) }?.let { return it }
        AgentEventDiff.changeHunks(input)?.let { hunks ->
            val changes = LineChanges.of(hunks)
            if (changes.added > 0 || changes.removed > 0) return changes
        }
        val oldText = input?.str("old_string") ?: input?.str("oldText") ?: input?.str("oldString")
        val newText = input?.str("new_string") ?: input?.str("newText") ?: input?.str("newString")
        if (oldText != null || newText != null) {
            val oldLines = if (oldText.isNullOrEmpty()) emptyList() else oldText.lines()
            val newLines = if (newText.isNullOrEmpty()) emptyList() else newText.lines()
            val added = (newLines - oldLines.toSet()).size.coerceAtLeast(if (newLines.size > oldLines.size) newLines.size - oldLines.size else 0)
            val removed = (oldLines - newLines.toSet()).size.coerceAtLeast(if (oldLines.size > newLines.size) oldLines.size - newLines.size else 0)
            if (added > 0 || removed > 0) return LineChanges(added, removed)
        }
        val explicitDiff = input?.str("patch") ?: input?.str("patchText") ?: input?.str("diff")
        val diffText = when {
            explicitDiff != null -> explicitDiff
            (result.startsWith("@@ ") || result.contains("\n@@ ")) &&
                (result.contains("diff --git") || result.contains("--- ") || result.contains("+++ ")) -> result
            else -> null
        }
        return diffText?.let { marked(it.lineSequence()) }
    }

    /** What a patch's [lines] add and remove, by the mark each starts with; null when nothing. */
    private fun marked(lines: Sequence<String>): LineChanges? {
        var added = 0
        var removed = 0
        lines.forEach { line ->
            if (line.startsWith("+") && !line.startsWith("+++")) added++
            if (line.startsWith("-") && !line.startsWith("---")) removed++
        }
        return LineChanges(added, removed).takeIf { added > 0 || removed > 0 }
    }

    /** Parses an install/update/uninstall job JSON object into lines, human phase, and optional `0f..1f` fraction. */
    fun formatInstallJob(obj: JsonObject?): AgentInstallJob? {
        if (obj == null) return null
        val kind = obj.str("kind") ?: "install"
        val running = obj.bool("running") == true
        val exitCode = obj.int("exit_code")
        val lines = obj.str("log").orEmpty()
            .replace("\r", "\n")
            .lineSequence()
            .map(String::trimEnd)
            .filter(String::isNotBlank)
            .toList()
            .takeLast(MAX_LOG_LINES)
        val fraction = parseFraction(lines, running, exitCode)
        val phase = inferPhase(kind, lines, running, exitCode)
        return AgentInstallJob(
            kind = kind,
            running = running,
            exitCode = exitCode,
            logLines = lines,
            phase = phase,
            fraction = fraction,
        )
    }

    private fun parseFraction(lines: List<String>, running: Boolean, exitCode: Int?): Float? {
        if (!running && exitCode == 0) return 1f
        for (line in lines.asReversed()) {
            val match = PERCENT_RE.findAll(line).lastOrNull() ?: continue
            val value = match.groupValues[1].toFloatOrNull() ?: continue
            if (value in 0f..100f) return (value / 100f).coerceIn(0f, 1f)
        }
        for (line in lines.asReversed()) {
            val match = MB_RATIO_RE.findAll(line).lastOrNull() ?: continue
            val done = match.groupValues[1].toFloatOrNull() ?: continue
            val total = match.groupValues[2].toFloatOrNull() ?: continue
            if (total > 0f && done >= 0f) return (done / total).coerceIn(0f, 1f)
        }
        return null
    }

    private fun inferPhase(kind: String, lines: List<String>, running: Boolean, exitCode: Int?): String {
        if (!running) {
            return when {
                exitCode == 0 -> when (kind) {
                    "update" -> "Updated"
                    "uninstall", "remove" -> "Removed"
                    else -> "Installed"
                }
                exitCode != null -> {
                    val err = lines.lastOrNull { it.trimStart().startsWith("Error:", ignoreCase = true) }
                        ?.trim()?.replaceFirst(ERROR_PREFIX_RE, "")?.trim()?.takeIf { it.isNotEmpty() }
                        ?: lines.lastOrNull { it.isNotBlank() }?.trim()
                    err?.take(MAX_PHASE_LEN) ?: "Stopped (exit $exitCode)"
                }
                else -> "Finished"
            }
        }
        if (kind == "uninstall" || kind == "remove") return "Removing files…"
        for (raw in lines.takeLast(8).asReversed()) {
            val line = raw.lowercase()
            when {
                "checking it on this device" in line -> return "Verifying on device…"
                "libatomic" in line -> return "Installing Node.js dependencies…"
                "node.js" in line || "node-v" in line -> return "Downloading Node.js…"
                "installing pnpm" in line -> return "Installing pnpm…"
                "verif" in line || "checksum" in line || "sha" in line -> return "Verifying download…"
                "extract" in line || "unpack" in line || "tar " in line -> return "Extracting binary…"
                "claude code" in line && "download" in line -> return "Downloading Claude Code…"
                "download" in line || "curl" in line || "fetching" in line -> return "Downloading release…"
                "npm " in line || "pnpm" in line || "adding" in line || "install" in line -> return "Installing packages…"
            }
        }
        return if (kind == "update") "Checking for updates…" else "Preparing installer…"
    }

    private const val MAX_PHASE_LEN = 120
    private val ERROR_PREFIX_RE = Regex("^Error:\\s*", RegexOption.IGNORE_CASE)
}
