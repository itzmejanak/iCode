package dev.icode.mobile.domain.phone

import dev.icode.mobile.domain.AssistantElsewhere
import dev.icode.mobile.domain.AssistantPermissions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneDiffTest {
    private fun el(num: Int, role: String, label: String, states: List<String> = emptyList(), app: String = "com.android.chrome") =
        PhoneElement(num, role, label, states, setOf(PhoneAbility.Tap), PhoneBounds(0, num * 50, 300, num * 50 + 40), app, listOf(0, num))

    @Test fun `summarizes field updates without leaking passwords and detects modal appearance`() {
        val before = PhoneScreen(
            id = 1,
            app = "com.android.chrome",
            title = "Signup",
            elements = listOf(
                el(1, "field", "Full Name", listOf("empty")),
                el(2, "field", "Password", listOf("password")),
                el(3, "checkbox", "Accept Terms", listOf("unchecked")),
            ),
            keyboard = false,
            web = true,
        )
        val afterForm = before.copy(
            id = 2,
            elements = listOf(
                el(1, "field", "Full Name", listOf("\"Alex Rivera\"")),
                el(2, "field", "Password", listOf("password")),
                el(3, "checkbox", "Accept Terms", listOf("checked")),
            ),
        )
        val formDiff = PhoneDiff.summarize(before, afterForm)
        assertTrue(formDiff.changed)
        assertFalse(formDiff.appChanged)
        assertTrue(formDiff.line.contains("\"Full Name\" → \"Alex Rivera\""))
        assertTrue(formDiff.line.contains("\"Accept Terms\" → checked"))
        assertFalse("Passwords must never appear in diff", formDiff.line.contains("Password"))

        val afterModal = afterForm.copy(
            id = 3,
            elements = afterForm.elements + listOf(
                el(4, "text", "Unexpected Security Notice"),
                el(5, "button", "Dismiss Notice"),
            ),
        )
        val modalDiff = PhoneDiff.summarize(afterForm, afterModal)
        assertTrue(modalDiff.changed)
        assertTrue(modalDiff.modalAppeared)
        assertTrue(modalDiff.line.contains("appeared:"))
        assertTrue(modalDiff.line.contains("Unexpected Security Notice"))
    }

    @Test fun `detects app switch and genuine no-op cleanly`() {
        val chrome = PhoneScreen(1, "com.android.chrome", "Chrome", listOf(el(1, "button", "Dead Decoy")), keyboard = false, web = true)
        val chromeFocused = chrome.copy(id = 2, elements = listOf(el(1, "button", "Dead Decoy", listOf("focused"))))
        val noop = PhoneDiff.summarize(chrome, chromeFocused)
        assertFalse("Button focus-only change must still report unchanged", noop.changed)
        assertEquals("Unchanged: no visible UI delta", noop.line)

        val settings = PhoneScreen(3, "com.android.settings", "Display", listOf(el(1, "switch", "Dark theme", listOf("on"), "com.android.settings")), keyboard = false)
        val switched = PhoneDiff.summarize(chrome, settings)
        assertTrue(switched.changed)
        assertTrue(switched.appChanged)
        assertTrue(switched.line.contains("switched to Display (com.android.settings)"))
    }

    @Test fun `placeAllowed reduces redundant SystemUI and browser-link prompts without weakening per-app boundaries`() {
        val chromeAllowed = setOf(AssistantPermissions.appRoot("com.android.chrome"))
        val sysui = AssistantElsewhere("System UI", AssistantPermissions.appRoot("com.android.systemui"), AssistantElsewhere.Kind.App)
        val links = AssistantElsewhere("Links", AssistantPermissions.appRoot("links"), AssistantElsewhere.Kind.App)
        val settings = AssistantElsewhere("Settings", AssistantPermissions.appRoot("com.android.settings"), AssistantElsewhere.Kind.App)
        val server = AssistantElsewhere("GitHub", AssistantPermissions.serverRoot("gh"), AssistantElsewhere.Kind.Server)

        // Before any app is approved, SystemUI and Links still require explicit approval.
        assertFalse(AssistantPermissions.placeAllowed(emptySet(), sysui))
        assertFalse(AssistantPermissions.placeAllowed(emptySet(), links))

        // Once Chrome is approved in the chat, SystemUI nav keys and web links don't re-nag,
        // while a different app (Settings) or MCP server still asks explicitly.
        assertTrue(AssistantPermissions.placeAllowed(chromeAllowed, sysui))
        assertTrue(AssistantPermissions.placeAllowed(chromeAllowed, links))
        assertFalse(AssistantPermissions.placeAllowed(chromeAllowed, settings))
        assertFalse(AssistantPermissions.placeAllowed(chromeAllowed, server))

        // Wildcard chat-level phone root grants non-refused apps, never MCP servers.
        val allPhone = setOf(AssistantPermissions.PHONE_ROOT)
        assertTrue(AssistantPermissions.placeAllowed(allPhone, settings))
        assertFalse(AssistantPermissions.placeAllowed(allPhone, server))
    }
}
