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
 * Extracts the bounded diff a coding agent's tool result describes, from structured patches, edit
 * arguments or unified patch text, using the same precedence as [AgentEventParser.extractLineChanges].
 */
internal object AgentEventDiff {
    fun extract(input: JsonObject?, result: String = "", structuredPatch: JsonArray? = null): AssistantDiff? {
        structuredPatch?.let { entries ->
            structuredHunks(entries)?.let { hunks -> return AssistantDiff.of(hunks) }
        }
        val oldText = input?.str("old_string") ?: input?.str("oldText") ?: input?.str("oldString")
        val newText = input?.str("new_string") ?: input?.str("newText") ?: input?.str("newString")
        if (oldText != null || newText != null) {
            val hunks = LineChanges.hunks(oldText, newText.orEmpty())
            if (hasChanges(hunks)) return AssistantDiff.of(hunks)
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

    private fun hunksOf(patch: String): List<GitDiffHunk>? =
        GitDiffParser.parse(patch).firstOrNull()?.hunks?.takeIf { hasChanges(it) }

    private fun hasChanges(hunks: List<GitDiffHunk>): Boolean =
        hunks.any { hunk -> hunk.lines.any { it.kind != GitDiffLineKind.Context } }

    private fun hasFileHeaders(patch: String): Boolean =
        patch.lineSequence().takeWhile { !it.startsWith("@@") }.any { line ->
            line.startsWith("diff --git ") || line.startsWith("--- ") || line.startsWith("+++ ")
        }

    private const val SYNTHETIC_HEADERS = "--- a/change\n+++ b/change"
}
