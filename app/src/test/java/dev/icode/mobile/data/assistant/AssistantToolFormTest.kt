package dev.icode.mobile.data.assistant

import dev.icode.mobile.data.assistant.tools.PhoneActSteps
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Some agents hand the model a tool's name alone, and it guesses the fields: it is told the right ones at once. */
class AssistantToolFormTest {
    private val steps = listOf(
        AssistantParameter("steps", "The steps", AssistantParameterType.Items(AssistantParameterType.Fields(PhoneActSteps.fields(vision = false)))),
        AssistantParameter("finish", "How it ends", AssistantParameterType.Choice(listOf("app", "answer")), required = false),
    )

    private fun misnamed(json: String, parameters: List<AssistantParameter> = steps) = AssistantToolForm.misnamed("phone_act", parameters, JSONObject(json))

    @Test fun `a field by another name is told, with the form the tool takes`() {
        // What Codex sent, word for word: its model had been given the name phone_act and nothing more.
        val said = misnamed("""{"steps":[{"find":"2","action":"tap"},{"action":"home"}]}""")!!
        assertTrue(said, said.startsWith("steps[0] needs “act”, and there is no “action”."))
        assertTrue(said, "phone_act takes {steps: [{act: tap | type | choose" in said && "find?: text" in said && "finish?: app | answer}" in said)
        assertTrue(misnamed("""{"actions":[{"act":"tap"}]}""")!!.startsWith("It needs “steps”, and there is no “actions”."))
    }

    @Test fun `what fits, and what the tool itself explains better, goes on to the tool`() {
        assertNull(misnamed("""{"steps":[{"act":"tap","element":3}],"finish":"app"}"""))
        // Some agents add a field of their own to every call.
        assertNull(misnamed("""{"steps":[{"act":"tap","element":3}],"toolSummary":"Taps"}"""))
        assertNull(misnamed("{}"))
        assertNull(misnamed("""{"steps":"tap"}"""))
        assertNull(misnamed("""{"steps":[1]}"""))
        assertNull("one that takes any field names them itself", misnamed("""{"env":{"A":"b"}}""", listOf(AssistantParameter("env", "", AssistantParameterType.Fields(listOf(AssistantParameter("PATH", "")), more = AssistantParameterType.Text)))))
    }

    @Test fun `a field given as nothing is missing`() {
        assertEquals("steps[1] needs “act”, and there is no “action”.", misnamed("""{"steps":[{"act":"tap","element":3},{"act":null,"action":"tap"}]}""")!!.lineSequence().first())
    }
}
