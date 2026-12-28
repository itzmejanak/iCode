package dev.icode.mobile.data.assistant.tools

import dev.icode.mobile.data.agents.AgentExecutionPolicy
import dev.icode.mobile.data.agents.AgentMcpBridge
import dev.icode.mobile.data.assistant.AssistantInstructions
import dev.icode.mobile.data.assistant.AssistantStep
import dev.icode.mobile.data.phone.PhoneControl
import dev.icode.mobile.domain.AgentPolicy
import dev.icode.mobile.domain.AssistantMode
import dev.icode.mobile.domain.AssistantPermission
import dev.icode.mobile.domain.CodingAgentKind
import dev.icode.mobile.domain.phone.CapabilityStatus
import dev.icode.mobile.domain.phone.PhoneAct
import dev.icode.mobile.domain.phone.PhoneCapabilityMatrix
import dev.icode.mobile.domain.phone.PhoneDirection
import dev.icode.mobile.domain.phone.PhoneFinish
import dev.icode.mobile.domain.phone.PhoneKey
import dev.icode.mobile.domain.phone.PhoneScreen
import dev.icode.mobile.domain.phone.PhoneScrollDistance
import dev.icode.mobile.domain.phone.PhoneShot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Umbrella #81 parity & integration checks across PhoneCapabilityMatrix, PhoneTools,
 * ready Internal tools, AgentMcpBridge (all 6 coding agents), and prompt instructions.
 */
class PhoneArchitectureIntegrationTest {
    @get:Rule val temp = TemporaryFolder()

    private val stubPhone = object : PhoneControl {
        override val on = false
        override val latest: PhoneScreen? = null
        override fun label(packageName: String) = packageName
        override fun appNamed(name: String): Pair<String, String>? = null
        override suspend fun screen(settle: Boolean): PhoneScreen = error("unused")
        override suspend fun act(number: Int, act: PhoneAct, expectedVersion: Long?): String = error("unused")
        override suspend fun tapAt(x: Int, y: Int, hold: Boolean, doubleTap: Boolean, expectedVersion: Long?): String = error("unused")
        override suspend fun typeFocused(text: String, replace: Boolean, submit: Boolean, expectedVersion: Long?): String = error("unused")
        override suspend fun swipe(direction: PhoneDirection, distance: PhoneScrollDistance, count: Int, expectedVersion: Long?): String = error("unused")
        override suspend fun drag(x1: Int, y1: Int, x2: Int, y2: Int, durationMillis: Long, holdStartMillis: Long, expectedVersion: Long?): String = error("unused")
        override suspend fun pinch(x: Int, y: Int, scale: Float, expectedVersion: Long?): String = error("unused")
        override suspend fun waitFor(seconds: Int): String = error("unused")
        override suspend fun key(key: PhoneKey, expectedVersion: Long?): String = error("unused")
        override suspend fun openApp(name: String): String = error("unused")
        override suspend fun openLink(link: String): String = error("unused")
        override suspend fun openSettings(name: String, app: String?): String = error("unused")
        override suspend fun picture(marked: Boolean, highDetail: Boolean): PhoneShot? = null
        override suspend fun clear() = Unit
        override fun finish(what: PhoneFinish) = Unit
    }

    @Test fun `matrix specs match registered tools with zero duplicates and honest deferred entries`() {
        val full = PhoneTools(stubPhone, AssistantStep()).all(includeVision = true)
        val fullNames = full.map { it.name }
        assertEquals("Duplicate tool registration found", fullNames.size, fullNames.toSet().size)

        val expectedImplemented = PhoneCapabilityMatrix.entries
            .filter { it.implemented }
            .mapNotNull { it.toolName }
            .toSet()
        assertEquals(emptySet<String>(), expectedImplemented - fullNames.toSet())
        assertTrue("Expected no placeholder toolName=null specs", PhoneCapabilityMatrix.entries.all { it.toolName != null && it.implemented })
    }

    @Test fun `readyTools exposes only service-independent Internal tools with zero duplicates`() {
        val ready = PhoneInternalTools(stubPhone, AssistantStep()).readyTools()
        val names = ready.map { it.name }
        assertEquals(names.size, names.toSet().size)
        assertEquals(
            setOf(
                "phone_capabilities", "phone_packages", "phone_launch", "phone_clipboard",
                "phone_settings", "phone_notifications", "phone_media", "phone_package_ops",
            ),
            names.toSet(),
        )
        assertFalse("phone_foreground" in names)
        assertFalse("phone_screen" in names)
    }

    @Test fun `all six coding agents receive every phone tool identically via AgentMcpBridge`() {
        val full = PhoneTools(stubPhone, AssistantStep()).all(includeVision = true)
        val expectedInternal = setOf(
            "phone_capabilities", "phone_foreground", "phone_packages", "phone_launch", "phone_clipboard",
            "phone_settings", "phone_notifications", "phone_media", "phone_package_ops",
        )
        // Verify filterSuperpowerTools preserves all phone tools and CodingAgentKind covers 6 harnesses.
        assertEquals(6, CodingAgentKind.entries.size)
        val bridged = AgentMcpBridge.filterSuperpowerTools(full).map { it.name }.toSet()
        assertEquals(full.map { it.name }.toSet(), bridged)
        assertTrue(bridged.containsAll(expectedInternal))
    }

    @Test fun `native and external agent instructions communicate unified routing invariants`() {
        val ws = AssistantWorkspace(workspace = null, paths = TestRuntime(temp.newFolder("rt")).paths)
        val fullPrompt = AssistantInstructions.of(ws, AssistantMode.Code, AssistantPermission.AskFirst, null, phoneTools = true)
        listOf("phone_capabilities", "phone_foreground", "phone_packages", "phone_launch", "phone_clipboard", "phone_settings", "phone_notifications", "phone_media", "phone_package_ops", "Scrolled past", "snapshot_version", "SCREEN_CHANGED", "AMBIGUOUS", "BACKGROUND_RESTRICTED", "USER_INTERRUPTED").forEach {
            assertTrue("Missing $it in full phone prompt", fullPrompt.contains(it))
        }

        val internalOnly = AssistantInstructions.of(ws, AssistantMode.Code, AssistantPermission.AskFirst, null, phoneTools = false, internalPhoneTools = true)
        assertTrue(internalOnly.contains("Accessibility Service is off"))
        assertTrue(internalOnly.contains("phone_packages"))
        assertTrue(internalOnly.contains("phone_settings"))
        assertFalse(internalOnly.contains("Read the screen with phone_screen"))

        val full = PhoneTools(stubPhone, AssistantStep()).all(includeVision = true)
        val agentPrompt = AgentExecutionPolicy.composePrompt("check apps", emptyList(), isNewSession = true, AgentPolicy(), full)
        listOf("phone_packages", "phone_launch", "phone_clipboard", "phone_settings", "phone_notifications", "phone_media", "phone_package_ops", "Scrolled past", "snapshot_version", "AMBIGUOUS", "SCREEN_CHANGED", "BACKGROUND_RESTRICTED", "USER_INTERRUPTED", "phone_hand_over").forEach {
            assertTrue("Missing $it in coding agent prompt", agentPrompt.contains(it))
        }
    }
}
