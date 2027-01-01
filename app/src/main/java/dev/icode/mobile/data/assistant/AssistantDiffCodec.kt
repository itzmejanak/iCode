package dev.icode.mobile.data.assistant

import dev.icode.mobile.domain.AssistantDiff
import dev.icode.mobile.domain.GitDiffHunk
import dev.icode.mobile.domain.GitDiffLine
import dev.icode.mobile.domain.GitDiffLineKind
import org.json.JSONArray
import org.json.JSONObject

/** JSON codec for a step's bounded [AssistantDiff], stored with its result in the chat file. */
internal object AssistantDiffCodec {
    fun encode(diff: AssistantDiff): JSONObject = JSONObject().apply {
        put("hunks", JSONArray().apply {
            diff.hunks.forEach { hunk ->
                val encoded = JSONObject().put("oldStart", hunk.oldStart).put("oldCount", hunk.oldCount)
                    .put("newStart", hunk.newStart).put("newCount", hunk.newCount)
                    .put("header", hunk.header).put("lines", JSONArray().apply {
                        hunk.lines.forEach { line ->
                            put(
                                JSONObject().put("kind", line.kind.name).put("text", line.text).apply {
                                    line.oldLine?.let { put("oldLine", it) }
                                    line.newLine?.let { put("newLine", it) }
                                },
                            )
                        }
                    })
                hunk.path?.let { encoded.put("path", it) }
                put(encoded)
            }
        })
        if (diff.truncated) put("truncated", true)
        if (!diff.numbered) put("numbered", false)
    }

    /** The stored diff, re-bounded; null when absent, malformed or holding no lines. */
    fun decode(json: JSONObject?): AssistantDiff? {
        json ?: return null
        return runCatching {
            val array = json.getJSONArray("hunks")
            val hunks = (0 until array.length()).map { index ->
                val hunk = array.getJSONObject(index)
                val linesJson = hunk.getJSONArray("lines")
                val lines = (0 until linesJson.length()).map { lineIndex ->
                    val line = linesJson.getJSONObject(lineIndex)
                    GitDiffLine(
                        kind = GitDiffLineKind.valueOf(line.getString("kind")),
                        oldLine = optionalInt(line, "oldLine"),
                        newLine = optionalInt(line, "newLine"),
                        text = line.getString("text"),
                    )
                }
                GitDiffHunk(
                    oldStart = hunk.getInt("oldStart"),
                    oldCount = hunk.getInt("oldCount"),
                    newStart = hunk.getInt("newStart"),
                    newCount = hunk.getInt("newCount"),
                    header = hunk.getString("header"),
                    lines = lines,
                    path = optionalString(hunk, "path"),
                )
            }
            AssistantDiff.of(hunks, numbered = json.optBoolean("numbered", true))?.let { bounded ->
                bounded.copy(truncated = bounded.truncated || json.optBoolean("truncated", false))
            }
        }.getOrNull()
    }

    private fun optionalInt(json: JSONObject, key: String): Int? =
        if (json.has(key) && !json.isNull(key)) json.getInt(key) else null

    private fun optionalString(json: JSONObject, key: String): String? =
        if (json.has(key) && !json.isNull(key)) json.getString(key) else null
}
