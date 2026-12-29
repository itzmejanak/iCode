package dev.icode.mobile.domain.phone

import dev.icode.mobile.domain.phone.PhonePolicyCategory.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What each call of a phone tool needs of the user's settings, by the tools' old names and their new ones. */
class PhoneNeedsTest {
    private val calls: List<Triple<String, JSONObject, Set<PhonePolicyCategory>>> = listOf(
        // Old names.
        call("phone_capabilities", ForegroundQuery),
        call("phone_foreground", ForegroundQuery),
        call("phone_packages", PackageCatalog, "query" to "maps"),
        call("phone_launch", AppLaunch, "package_name" to "com.maps"),
        call("phone_launch", AppLaunch, "settings" to "Wi-Fi", "action" to "view"),
        call("phone_launch", IntentLaunch, "action" to "send", "file_path" to "/a.txt"),
        call("phone_launch", IntentLaunch, "data_uri" to "geo:0,0"),
        call("phone_launch", ForegroundQuery, "data_uri" to "geo:0,0", "resolve_only" to true),
        call("phone_open_app", AppLaunch, "name" to "Maps"),
        call("phone_open", IntentLaunch, "link" to "https://example.com"),
        call("phone_open", AppLaunch, "settings" to "Wi-Fi", "link" to " "),
        call("phone_clipboard", ClipboardRead, "action" to "get"),
        call("phone_clipboard", ClipboardRead, "action" to " Read "),
        call("phone_clipboard", ClipboardWrite, "action" to "set", "text" to "x"),
        call("phone_clipboard", ClipboardWrite, "action" to "undo"),
        call("phone_settings", DeviceSettings, "action" to "get"),
        call("phone_notifications", Notifications, "action" to "list"),
        call("phone_media", MediaFiles, "action" to "query"),
        call("phone_package_ops", PackageManagement, "action" to "inspect"),
        call("phone_screen", UiObservation), call("phone_look", UiObservation), call("phone_wait", UiObservation),
        call("phone_hand_over", UiObservation, "reason" to "password"), call("phone_done", UiObservation, "show" to "app"),
        call("phone_tap", UiInteraction, "element" to 1), call("phone_type", UiInteraction, "text" to "x"),
        call("phone_fill", UiInteraction), call("phone_actions", UiInteraction), call("phone_scroll", UiInteraction),
        call("phone_drag", UiInteraction), call("phone_pinch", UiInteraction), call("phone_key", UiInteraction, "key" to "home"),
        // New names.
        call("phone_see", UiObservation), call("phone_see", UiObservation, "show" to "picture"), call("phone_see", ForegroundQuery, "show" to "app"),
        call("phone_open", AppLaunch, "app" to "Maps"),
        call("phone_open", AppLaunch, "app" to "Notes", "check" to "duplicates"),
        call("phone_open", ForegroundQuery, "link" to "geo:0,0", "check" to " Handlers "),
        call("phone_open", IntentLaunch, "file" to "/a.txt", "action" to "send"),
        call("phone_act", UiInteraction, "steps" to steps("tap" to null)),
        call("phone_apps", PackageCatalog, "query" to "maps"),
        call("phone_apps", PackageManagement, "action" to "app_info"),
    ) + listOf(
        Triple("phone_act", JSONObject().put("steps", steps("tap" to null, "open" to JSONObject().put("app", "Maps"))), setOf(UiInteraction, AppLaunch)),
        Triple("phone_act", JSONObject().put("steps", steps(" Open" to JSONObject().put("link", "https://example.com"))), setOf(UiInteraction, IntentLaunch)),
    )

    @Test
    fun `every group stops, asks for or lets run each call that needs it, whatever the tool is called`() {
        assertEquals("every group is tried", PhonePolicyCategory.entries.toSet(), calls.flatMap { it.third }.toSet())
        calls.forEach { (tool, arguments, groups) ->
            val needs = PhoneNeeds.of(tool, arguments)!!
            assertEquals("$tool $arguments", groups, needs.parts.map { it.policyCategory }.toSet())
            PhonePolicyCategory.entries.forEach { group ->
                fun with(tier: ControlTier) = PhonePolicyCategory.entries.associateWith { ControlTier.Free } + (group to tier)
                val its = group in groups
                assertEquals("$tool, ${group.id} at Never", its, needs.refusal(with(ControlTier.Never)) != null)
                assertEquals("$tool, ${group.id} at Confirm", its, needs.asks(with(ControlTier.Confirm)))
                assertFalse("$tool, ${group.id} at Notify", needs.asks(with(ControlTier.Notify)) || needs.refusal(with(ControlTier.Notify)) != null)
                assertFalse("$tool, ${group.id} at Free", needs.asks(with(ControlTier.Free)) || needs.refusal(with(ControlTier.Free)) != null)
            }
        }
    }

    @Test
    fun `a group the user never set is as strict as it comes`() {
        assertTrue(PhoneNeeds.of("phone_clipboard", JSONObject().put("action", "get"))!!.asks(emptyMap()))
        assertFalse(PhoneNeeds.of("phone_screen", JSONObject())!!.asks(emptyMap()))
    }

    @Test
    fun `installing, uninstalling and stopping an app always asks, by either name`() {
        val free = PhonePolicyCategory.entries.associateWith { ControlTier.Free }
        listOf("phone_package_ops", "phone_apps").forEach { tool ->
            listOf("install", " Uninstall", "force_stop").forEach { assertTrue("$tool $it", PhoneNeeds.of(tool, JSONObject().put("action", it))!!.asks(free)) }
            listOf("inspect", "app_info", "verify_state").forEach { assertFalse("$tool $it", PhoneNeeds.of(tool, JSONObject().put("action", it))!!.asks(free)) }
        }
    }

    @Test
    fun `a phone tool without a group is refused, a tool of anything else is not a phone tool`() {
        assertNotNull(PhoneNeeds.of("phone_new", JSONObject())!!.refusal(emptyMap()))
        listOf("read_file", "phone__ring", "phone_2__ring", "web_search").forEach { assertNull(it, PhoneNeeds.of(it, JSONObject())) }
    }

    private fun call(tool: String, group: PhonePolicyCategory, vararg arguments: Pair<String, Any>) = Triple(tool, JSONObject(arguments.toMap()), setOf(group))

    private fun steps(vararg steps: Pair<String, JSONObject?>) = JSONArray().apply { steps.forEach { (act, more) -> put((more ?: JSONObject()).put("act", act)) } }
}
