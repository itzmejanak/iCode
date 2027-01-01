package dev.icode.mobile.data.assistant

import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantDiff
import dev.icode.mobile.domain.AssistantMessage
import dev.icode.mobile.domain.AssistantResult
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.GitDiffHunk
import dev.icode.mobile.domain.GitDiffLine
import dev.icode.mobile.domain.GitDiffLineKind
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AssistantDiffCodecTest {
    @get:Rule val temp = TemporaryFolder()

    private fun line(kind: GitDiffLineKind, oldLine: Int?, newLine: Int?, text: String) =
        GitDiffLine(kind, oldLine, newLine, text)

    private val diff = AssistantDiff(
        listOf(
            GitDiffHunk(
                10, 3, 10, 3, "@@ -10,3 +10,3 @@ fun demo()",
                listOf(
                    line(GitDiffLineKind.Context, 10, 10, "before"),
                    line(GitDiffLineKind.Removed, 11, null, "old"),
                    line(GitDiffLineKind.Added, null, 11, "new"),
                    line(GitDiffLineKind.Context, 12, 12, "after"),
                ),
            ),
        ),
    )

    @Test fun `a stored diff round-trips and omits false and absent fields`() {
        val json = AssistantDiffCodec.encode(diff)
        assertFalse(json.has("truncated"))
        val lines = json.getJSONArray("hunks").getJSONObject(0).getJSONArray("lines")
        assertFalse(lines.getJSONObject(1).has("newLine"))
        assertFalse(lines.getJSONObject(2).has("oldLine"))
        assertEquals(10, lines.getJSONObject(0).getInt("oldLine"))
        assertEquals(diff, AssistantDiffCodec.decode(json))

        val truncated = diff.copy(truncated = true)
        val truncatedJson = AssistantDiffCodec.encode(truncated)
        assertTrue(truncatedJson.getBoolean("truncated"))
        assertEquals(truncated, AssistantDiffCodec.decode(truncatedJson))

        val named = diff.copy(
            hunks = diff.hunks.map { it.copy(path = "src/A.kt") },
            numbered = false,
        )
        val namedJson = AssistantDiffCodec.encode(named)
        assertFalse(namedJson.getBoolean("numbered"))
        assertEquals("src/A.kt", namedJson.getJSONArray("hunks").getJSONObject(0).getString("path"))
        assertEquals(named, AssistantDiffCodec.decode(namedJson))
    }

    @Test fun `absent, malformed and empty stored diffs decode as none`() {
        assertNull(AssistantDiffCodec.decode(null))
        assertNull(AssistantDiffCodec.decode(JSONObject()))
        assertNull(AssistantDiffCodec.decode(JSONObject().put("hunks", "not an array")))
        assertNull(AssistantDiffCodec.decode(JSONObject().put("hunks", JSONArray())))
        assertNull(AssistantDiffCodec.decode(JSONObject("""{"hunks":[{"oldStart":1}]}""")))
        val badKind = AssistantDiffCodec.encode(diff).apply {
            getJSONArray("hunks").getJSONObject(0).getJSONArray("lines")
                .getJSONObject(1).put("kind", "Unknown")
        }
        assertNull(AssistantDiffCodec.decode(badKind))
    }

    @Test fun `stored truncation is kept and oversized stored diffs are bounded again`() {
        val stored = AssistantDiffCodec.encode(diff).put("truncated", true)
        assertEquals(diff.copy(truncated = true), AssistantDiffCodec.decode(stored))

        val many = (0 until AssistantDiff.MAX_LINES + 5).map {
            line(GitDiffLineKind.Added, null, it + 1, "line $it")
        }
        val oversized = AssistantDiff(
            listOf(GitDiffHunk(0, 0, 1, many.size, "@@ -0,0 +1,${many.size} @@", many)),
        )
        val decoded = AssistantDiffCodec.decode(AssistantDiffCodec.encode(oversized))!!
        assertTrue(decoded.truncated)
        assertEquals(AssistantDiff.MAX_LINES, decoded.hunks.single().lines.size)
        assertEquals(AssistantDiff.MAX_LINES, decoded.hunks.single().newCount)
    }

    @Test fun `a chat without a stored diff still reads, and one with a diff keeps it`() {
        val folder = temp.newFolder("workspace")
        val call = AssistantCall("c1", "edit_file", "{}", "Edit a.kt", AssistantToolKind.Change, file = "a.kt")
        val legacy = AssistantMessage.Results(listOf(AssistantResult("c1", "edit_file", "Edited a.kt", failed = false)))
        val legacyJson = AssistantChatCodec.encode(folder, legacy)
        assertFalse(legacyJson.getJSONArray("results").getJSONObject(0).has("diff"))
        assertEquals(legacy, AssistantChatCodec.decode(folder, legacyJson))

        val withDiff = AssistantMessage.Results(
            listOf(AssistantResult("c1", "edit_file", "Edited a.kt", failed = false, diff = diff)),
        )
        val encoded = AssistantChatCodec.encode(folder, withDiff)
        assertTrue(encoded.getJSONArray("results").getJSONObject(0).has("diff"))
        assertEquals(withDiff, AssistantChatCodec.decode(folder, encoded))
        assertNull((AssistantChatCodec.decode(folder, legacyJson) as AssistantMessage.Results).results.single().diff)
    }
}
