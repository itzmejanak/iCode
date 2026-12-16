package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.assistant.AssistantToolException
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.phone.PhoneAbility
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneBatchReport
import dev.icode.mobile.domain.phone.PhoneBounds
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneElement
import dev.icode.mobile.domain.phone.PhoneFieldEntry
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhoneScreen
import dev.icode.mobile.domain.phone.PhoneShot
import dev.icode.mobile.domain.phone.PhoneStep
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneBatchToolsTest {
    private class StubPhone : PhoneControl {
        var filled: List<PhoneFieldEntry> = emptyList()
        var tapAfter: Int? = null
        var ranSteps: List<PhoneStep> = emptyList()
        var finished: PhoneFinish? = null
        var screenReads = 0
        override val on = true
        override var latest: PhoneScreen? = PhoneScreen(
            id = 1,
            app = "com.android.chrome",
            title = "Form",
            elements = listOf(
                PhoneElement(1, "field", "Name", listOf("empty"), setOf(PhoneAbility.Type), PhoneBounds(0, 0, 100, 40), "com.android.chrome", listOf(0, 1), inWeb = true),
                PhoneElement(2, "field", "Email", listOf("empty"), setOf(PhoneAbility.Type), PhoneBounds(0, 50, 100, 90), "com.android.chrome", listOf(0, 2), inWeb = true),
                PhoneElement(3, "button", "Submit", emptyList(), setOf(PhoneAbility.Tap), PhoneBounds(0, 100, 100, 140), "com.android.chrome", listOf(0, 3), inWeb = true),
            ),
            keyboard = false,
            web = true,
        )

        override fun label(packageName: String) = "Chrome"
        override fun appNamed(name: String): Pair<String, String>? = null
        override suspend fun screen(settle: Boolean): PhoneScreen {
            screenReads++
            return latest!!.copy(id = screenReads + 1).also { latest = it }
        }
        override suspend fun act(number: Int, act: PhoneAct) = "OK"
        override suspend fun tapAt(x: Int, y: Int, hold: Boolean, doubleTap: Boolean) = "OK"
        override suspend fun typeFocused(text: String, replace: Boolean, submit: Boolean) = "OK"
        override suspend fun swipe(direction: PhoneDirection) = "OK"
        override suspend fun drag(x1: Int, y1: Int, x2: Int, y2: Int, durationMillis: Long, holdStartMillis: Long) = "OK"
        override suspend fun pinch(x: Int, y: Int, scale: Float) = "OK"
        override suspend fun waitFor(seconds: Int) = "Waited"
        override suspend fun key(key: PhoneKey) = "Pressed"
        override suspend fun openApp(name: String) = "Opened"
        override suspend fun openLink(link: String) = "Opened"
        override suspend fun openSettings(name: String, app: String?) = "Opened"
        override suspend fun picture(marked: Boolean, highDetail: Boolean): PhoneShot? = null
        override suspend fun clear() = Unit
        override fun finish(what: PhoneFinish) { finished = what }

        override suspend fun fill(fields: List<PhoneFieldEntry>, tapAfter: Int?): PhoneBatchReport {
            filled = fields
            this.tapAfter = tapAfter
            return PhoneBatchReport(fields.size + if (tapAfter != null) 1 else 0, fields.size + if (tapAfter != null) 1 else 0, listOf("[1] Name: ok", "[2] Email: ok"))
        }

        override suspend fun runSteps(steps: List<PhoneStep>): PhoneBatchReport {
            ranSteps = steps
            return PhoneBatchReport(1, steps.size, listOf("[3] Submit: Tapped"), stoppedReason = "after step 1: unexpected modal dialog appeared")
        }
    }

    @Test fun `phone_fill executes multi-field batch and applies inline finish`() = runBlocking {
        val phone = StubPhone()
        val tool = PhoneTools(phone, AssistantStep()).all().first { it.name == "phone_fill" }
        val args = JSONObject(
            """{"fields":[{"element":1,"text":"Alex"},{"element":2,"text":"a@b.dev","replace":false}],"tap_after":3,"finish":"app"}""",
        )

        val out = tool.run(args)
        assertEquals(listOf(PhoneFieldEntry(1, "Alex", true), PhoneFieldEntry(2, "a@b.dev", false)), phone.filled)
        assertEquals(3, phone.tapAfter)
        assertEquals(PhoneFinish.App, phone.finished)
        assertEquals(1, phone.screenReads)
        assertTrue(out.contains("Completed 3/3 steps"))
    }

    @Test fun `phone_actions parses typed steps and surfaces early surprise abort`() = runBlocking {
        val phone = StubPhone()
        val tool = PhoneTools(phone, AssistantStep()).all().first { it.name == "phone_actions" }
        val args = JSONObject(
            """{"steps":[{"act":"tap","element":3},{"act":"type","element":1,"text":"hi"},{"act":"scroll","direction":"down"},{"act":"key","key":"enter"},{"act":"wait","seconds":2}]}""",
        )

        val out = tool.run(args)
        assertEquals(5, phone.ranSteps.size)
        assertTrue(phone.ranSteps[0] is PhoneStep.Tap)
        assertTrue(phone.ranSteps[1] is PhoneStep.Type)
        assertEquals(PhoneStep.Scroll(PhoneDirection.Down, null), phone.ranSteps[2])
        assertEquals(PhoneStep.Key(PhoneKey.Enter), phone.ranSteps[3])
        assertEquals(PhoneStep.Wait(2), phone.ranSteps[4])
        assertTrue(out.contains("stopped early: after step 1: unexpected modal dialog appeared"))
    }

    @Test fun `invalid finish value is refused cleanly`() = runBlocking {
        val phone = StubPhone()
        val tool = PhoneTools(phone, AssistantStep()).all().first { it.name == "phone_tap" }
        val err = runCatching { tool.run(JSONObject("""{"element":3,"finish":"invalid"}""")) }.exceptionOrNull()
        assertTrue(err is AssistantToolException)
    }
}
