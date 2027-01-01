package dev.icode.mobile.data.agents

import dev.icode.mobile.data.git.GitDiffParser
import dev.icode.mobile.domain.AssistantDiff
import dev.icode.mobile.domain.GitDiffHunk
import dev.icode.mobile.domain.GitDiffLineKind
import dev.icode.mobile.domain.LineChanges
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Extracts the bounded diff a coding agent's tool result describes, from structured patches, Codex
 * file changes, edit arguments or unified patch text, using the same precedence as
 * [AgentEventParser.extractLineChanges].
 */
internal object AgentEventDiff {
    fun extract(
        input: JsonObject?,
        result: String = "",
        structuredPatch: JsonArray? = null,
        cwd: String? = null,
    ): AssistantDiff? {
        structuredPatch?.let { entries ->
            structuredHunks(entries)?.let { hunks -> return AssistantDiff.of(hunks) }
        }
        changeHunks(input, cwd)?.let { hunks -> return AssistantDiff.of(hunks) }
        val oldText = input?.str("old_string") ?: input?.str("oldText") ?: input?.str("oldString")
        val newText = input?.str("new_string") ?: input?.str("newText") ?: input?.str("newString")
        if (oldText != null || newText != null) {
            val hunks = LineChanges.hunks(oldText, newText.orEmpty())
            if (hasChanges(hunks)) return AssistantDiff.of(hunks, numbered = false)
        }
        val explicitDiff = input?.str("patch") ?: input?.str("patchText") ?: input?.str("diff")
        val diffText = when {
            explicitDiff != null -> explicitDiff
            (result.startsWith("@@ ") || result.contains("\n@@ ")) &&
                (result.contains("diff --git") || result.contains("--- ") || result.contains("+++ ")) -> result
            else -> null
        }
        return diffText?.let { raw ->
            val text = if (hasFileHeaders(raw)) raw else "$SYNTHETIC_HEADERS\n$raw"
            hunksOf(text)?.let { hunks -> AssistantDiff.of(hunks) }
        }
    }

    /**
     * Codex `fileChange` items carry a `changes` array: each entry names a `path`, a `kind` and its
     * `diff` (for add and delete, the whole file's content). All entries' hunks are returned.
     */
    fun changeHunks(input: JsonObject?, cwd: String? = null): List<GitDiffHunk>? {
        val entries = input?.arr("changes") ?: return null
        val hunks = mutableListOf<GitDiffHunk>()
        for (element in entries) {
            val entry = element.asObj() ?: continue
            val rawPath = entry.str("path")?.takeIf { it.isNotBlank() }
            val path = rawPath?.let { raw ->
                if (cwd != null) AgentEventParser.relativeFile(raw, cwd) ?: raw else raw
            }
            val kind = entry.obj("kind")?.str("type") ?: entry.str("kind")
            val diff = entry.str("diff") ?: entry.str("unified_diff") ?: entry.str("unifiedDiff") ?: continue
            val parsed = when (kind?.lowercase()) {
                "add" -> LineChanges.hunks(null, diff)
                "delete" -> LineChanges.hunks(diff, "")
                else -> {
                    val text = if (hasFileHeaders(diff)) diff else "$SYNTHETIC_HEADERS\n$diff"
                    GitDiffParser.parse(text).flatMap { file -> file.hunks }
                }
            }
            if (hasChanges(parsed)) {
                hunks += if (path != null) parsed.map { hunk -> hunk.copy(path = path) } else parsed
            }
        }
        return hunks.takeIf { hasChanges(it) }
    }

    private fun structuredHunks(entries: JsonArray): List<GitDiffHunk>? {
        val parts = mutableListOf("--- a/change", "+++ b/change")
        var found = false
        for (element in entries) {
            val entry = element.asObj() ?: continue
            val lines = entry.arr("lines").orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            if (lines.isEmpty()) continue
            if (lines.none { it.startsWith("@@") }) {
                val oldStart = entry.int("oldStart") ?: continue
                val oldLines = entry.int("oldLines") ?: continue
                val newStart = entry.int("newStart") ?: continue
                val newLines = entry.int("newLines") ?: continue
                parts += "@@ -$oldStart,$oldLines +$newStart,$newLines @@"
            }
            parts += lines
            found = true
        }
        if (!found) return null
        return hunksOf(parts.joinToString("\n"))
    }

    /**
     * Every file's hunks. A patch naming several files names each hunk's file so the view can tell
     * them apart; a one-file patch needs no name, as its step already names the file.
     */
    private fun hunksOf(patch: String, fallbackPath: String? = null): List<GitDiffHunk>? {
        val files = GitDiffParser.parse(patch)
        val named = files.size > 1
        val hunks = files.flatMap { file ->
            val path = fallbackPath ?: file.path.takeIf { named && it.isNotBlank() }
            file.hunks.map { hunk -> if (path != null) hunk.copy(path = hunk.path ?: path) else hunk }
        }
        return hunks.takeIf { hasChanges(it) }
    }

    private fun hasChanges(hunks: List<GitDiffHunk>): Boolean =
        hunks.any { hunk -> hunk.lines.any { it.kind != GitDiffLineKind.Context } }

    private fun hasFileHeaders(patch: String): Boolean =
        patch.lineSequence().takeWhile { !it.startsWith("@@") }.any { line ->
            line.startsWith("diff --git ") || line.startsWith("--- ") || line.startsWith("+++ ")
        }

    private const val SYNTHETIC_HEADERS = "--- a/change\n+++ b/change"
}
