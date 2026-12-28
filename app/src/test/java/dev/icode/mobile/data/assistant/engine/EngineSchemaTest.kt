package dev.icode.mobile.data.assistant.engine

import dev.icode.mobile.data.assistant.AssistantParameter
import dev.icode.mobile.data.assistant.AssistantParameterType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineSchemaTest {
    private val cut = "{\"command\":\"python3 - <<'EOF'\\nimport json\\nprint(\\\"F) Fix the docs"

    @Test fun `standard JSON Schema encodes primitives, choices, lists, objects, and unions`() {
        val schema = EngineSchema.schemaOf(
            listOf(
                AssistantParameter("mode", "Mode", AssistantParameterType.Choice(listOf("open", "closed")), true),
                AssistantParameter("ids", "IDs", AssistantParameterType.Items(AssistantParameterType.Integer), false),
                AssistantParameter(
                    "meta",
                    "Meta",
                    AssistantParameterType.Fields(
                        listOf(AssistantParameter("flag", "Flag", AssistantParameterType.Boolean, true)),
                        more = AssistantParameterType.Number,
                    ),
                    true,
                ),
                AssistantParameter(
                    "val",
                    "Union",
                    AssistantParameterType.OneOf(
                        listOf(
                            AssistantParameter("a", "", AssistantParameterType.Text),
                            AssistantParameter("b", "", AssistantParameterType.Integer),
                        ),
                    ),
                    false,
                ),
            ),
        )
        assertEquals("object", schema["type"]?.jsonPrimitive?.content)
        assertEquals(listOf("mode", "meta"), schema["required"]?.jsonArray?.map { it.jsonPrimitive.content })
        val props = schema["properties"]!!.jsonObject
        assertEquals(listOf("open", "closed"), props["mode"]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("integer", props["ids"]!!.jsonObject["items"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("number", props["meta"]!!.jsonObject["additionalProperties"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(listOf("string", "integer"), props["val"]!!.jsonObject["anyOf"]!!.jsonArray.map { it.jsonObject["type"]!!.jsonPrimitive.content })
    }

    @Test fun `Gemini schema uses uppercase types and omits boolean additionalProperties`() {
        val schema = EngineSchema.geminiSchemaOf(
            listOf(
                AssistantParameter("count", "How many", AssistantParameterType.Integer, true),
                AssistantParameter("tags", "Tags", AssistantParameterType.Items(AssistantParameterType.Text), false),
                AssistantParameter("extra", "Map", AssistantParameterType.Fields(emptyList(), more = AssistantParameterType.Number), false),
            ),
        )
        assertEquals("OBJECT", schema["type"]?.jsonPrimitive?.content)
        val props = schema["properties"]!!.jsonObject
        assertEquals("INTEGER", props["count"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("ARRAY", props["tags"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("STRING", props["tags"]!!.jsonObject["items"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertFalse(props["extra"]!!.jsonObject.containsKey("additionalProperties"))
    }

    @Test fun `unreadable arguments are wrapped safely and restored for refusal reporting`() {
        assertEquals("""{"path":"a.kt"}""", EngineSchema.readable("""{"path":"a.kt"}"""))
        assertEquals("{}", EngineSchema.readable(""))
        assertEquals("{}", EngineSchema.readable("  "))
        for (written in listOf(cut, "{not json", "[1,2]", "\"a.kt\"")) {
            val wrapped = EngineSchema.readable(written)
            assertTrue(wrapped, Json.parseToJsonElement(wrapped) is JsonObject)
            assertEquals(written, EngineSchema.unreadable(wrapped))
        }
        assertNull(EngineSchema.unreadable("""{"path":"a.kt"}"""))
        assertTrue(EngineSchema.refusal(cut).contains("cut at the output limit"))
    }

    @Test fun `leading think blocks split cleanly into reasoning and answer`() {
        assertEquals("plan" to "answer", EngineSchema.thinking("<think>plan</think>answer"))
        assertEquals("plan, cut" to "", EngineSchema.thinking("<think>plan, cut"))
        assertEquals("" to "No <think> here", EngineSchema.thinking("No <think> here"))
    }
}
