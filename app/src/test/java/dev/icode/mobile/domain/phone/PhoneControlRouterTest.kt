package dev.icode.mobile.domain.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Deterministic routing matrix, no-silent-fallback, and interruption tests (#81, #82). */
class PhoneControlRouterTest {
    private val readyDevice = DeviceControlState(serviceOn = true, shizukuReady = false, iCodeForeground = true, screenLocked = false)
    private val defaults = PhonePolicyCategory.defaults()

    @Test
    fun `corpus cases route deterministically with zero agent observations for internal operations`() {
        val cases = listOf(
            // Internal P0-F / P0 cases (Cases 1–8, 10)
            Triple("phone_packages", ControlLayer.Internal, VerificationClass.None),
            Triple("phone_foreground", ControlLayer.Internal, VerificationClass.None),
            Triple("phone_launch", ControlLayer.Internal, VerificationClass.ForegroundMatch),
            Triple("phone_clipboard_get", ControlLayer.Internal, VerificationClass.ReadBack),
            Triple("phone_clipboard_set", ControlLayer.Internal, VerificationClass.ReadBack),
            Triple("phone_clipboard_clear", ControlLayer.Internal, VerificationClass.ReadBack),
            // UI P0 cases (Cases 11–16)
            Triple("phone_screen", ControlLayer.Ui, VerificationClass.None),
            Triple("phone_look", ControlLayer.Ui, VerificationClass.None),
            Triple("phone_tap", ControlLayer.Ui, VerificationClass.ScreenDelta),
            Triple("phone_type", ControlLayer.Ui, VerificationClass.ScreenDelta),
            Triple("phone_fill", ControlLayer.Ui, VerificationClass.ScreenDelta),
            Triple("phone_actions", ControlLayer.Ui, VerificationClass.ScreenDelta),
            Triple("phone_hand_over", ControlLayer.Ui, VerificationClass.None),
            // Cooperative P0 cases (Cases 17, 18, 19, 23, 26)
            Triple("duplicate_identity_probe", ControlLayer.Cooperative, VerificationClass.DualLayer),
            Triple("cross_app_clipboard_transfer", ControlLayer.Cooperative, VerificationClass.DualLayer),
            Triple("build_install_launch_verify", ControlLayer.Cooperative, VerificationClass.DualLayer),
            Triple("file_share_transfer", ControlLayer.Cooperative, VerificationClass.DualLayer),
        )
        cases.forEach { (id, expectedLayer, expectedVerify) ->
            val first = PhoneControlRouter.route(RouteRequest(id, hasCanonicalTarget = expectedLayer == ControlLayer.Internal), readyDevice, defaults)
            val second = PhoneControlRouter.route(RouteRequest(id, hasCanonicalTarget = expectedLayer == ControlLayer.Internal), readyDevice, defaults)
            assertEquals("Route for $id must be deterministic", first, second)
            assertTrue("Expected $id to be allowed: ${first.blocked}", first.allowed)
            assertEquals(expectedLayer, first.layer)
            assertEquals(expectedVerify, first.verification)
            assertTrue(first.decidingDimension.isNotBlank())
            if (expectedLayer == ControlLayer.Internal) {
                assertEquals("Internal $id must cost 0 agent observations", 0, first.expectedCost.agentObservations)
            }
        }
    }

    @Test
    fun `implemented P1 and P2 system capabilities route cleanly with zero observations`() {
        listOf(
            "settings_device_state" to "phone_settings",
            "notifications_access" to "phone_notifications",
            "media_file_query" to "phone_media",
            "package_management_ops" to "phone_package_ops",
        ).forEach { (id, expectedTool) ->
            val decision = PhoneControlRouter.route(RouteRequest(id), readyDevice, defaults)
            assertTrue("Expected $id to be allowed: ${decision.blocked}", decision.allowed)
            assertEquals(ControlLayer.Internal, decision.layer)
            assertEquals(expectedTool, decision.spec.toolName)
            assertEquals(0, decision.expectedCost.agentObservations)
        }
    }

    @Test
    fun `blocked preconditions return typed errors for Never tier, locked screen, service off, and background clipboard`() {
        val neverTiers = defaults + (PhonePolicyCategory.PackageCatalog to ControlTier.Never)
        val blockedTier = PhoneControlRouter.route(RouteRequest("phone_packages"), readyDevice, neverTiers)
        assertEquals(PhoneErrorCode.PERMISSION_DENIED, blockedTier.blocked?.code)

        val locked = PhoneControlRouter.route(RouteRequest("phone_tap"), readyDevice.copy(screenLocked = true), defaults)
        assertEquals(PhoneErrorCode.HAND_OVER, locked.blocked?.code)

        val sensitive = PhoneControlRouter.route(RouteRequest("phone_type", sensitiveBoundary = true), readyDevice, defaults)
        assertEquals(PhoneErrorCode.HAND_OVER, sensitive.blocked?.code)

        val serviceOff = PhoneControlRouter.route(RouteRequest("phone_screen"), readyDevice.copy(serviceOn = false), defaults)
        assertEquals(PhoneErrorCode.UNAVAILABLE, serviceOff.blocked?.code)

        val bgClipboard = PhoneControlRouter.route(RouteRequest("phone_clipboard_get"), readyDevice.copy(iCodeForeground = false), defaults)
        assertEquals(PhoneErrorCode.BACKGROUND_RESTRICTED, bgClipboard.blocked?.code)
        assertNotNull(bgClipboard.blocked?.recovery)

        val unknown = PhoneControlRouter.route(RouteRequest("nonexistent_cap"), readyDevice, defaults)
        assertEquals(PhoneErrorCode.NOT_FOUND, unknown.blocked?.code)
    }

    @Test
    fun `USER_INTERRUPTED separates completed verified steps from unexecuted pending work`() {
        val report = PhoneBatchReport(
            completed = 2,
            total = 3,
            steps = listOf("[1] Name: ok", "[2] Email: ok"),
            interrupted = true,
            pendingStep = "[3] Submit",
        )
        assertTrue(report.aborted)
        val formatted = report.format()
        assertTrue(formatted.startsWith("[USER_INTERRUPTED]"))
        assertTrue(formatted.contains("Completed and verified (do not repeat):"))
        assertTrue(formatted.contains("[1] Name: ok"))
        assertTrue(formatted.contains("[2] Email: ok"))
        assertTrue(formatted.contains("Unexecuted pending step: [3] Submit"))
    }

    @Test
    fun `policy tier defaults and persistence encoding round-trip cleanly`() {
        assertEquals(ControlTier.Confirm, defaults[PhonePolicyCategory.ClipboardRead])
        assertEquals(ControlTier.Notify, defaults[PhonePolicyCategory.ClipboardWrite])
        assertEquals(ControlTier.Notify, defaults[PhonePolicyCategory.PackageCatalog])
        assertEquals(ControlTier.Confirm, defaults[PhonePolicyCategory.IntentLaunch])
        assertEquals(ControlTier.Free, defaults[PhonePolicyCategory.ForegroundQuery])

        val custom = defaults + (PhonePolicyCategory.PackageCatalog to ControlTier.Confirm) + (PhonePolicyCategory.ClipboardRead to ControlTier.Never)
        val encoded = PhonePolicyCategory.encodeTiers(custom)
        assertEquals(custom, PhonePolicyCategory.parseTiers(encoded))
        assertEquals(defaults, PhonePolicyCategory.parseTiers("bad=entry,unknown=confirm"))
    }

    @Test
    fun `narration is single-line capped and metadata redaction never leaks raw values`() {
        val line = PhoneControlRouter.narrate(ControlLayer.Internal, "Opened\napp", "dev.icode.mobile\tdebug", "verified")
        assertFalse(line.contains('\n'))
        assertFalse(line.contains('\t'))
        assertTrue(line.startsWith("Internal · Opened app"))
        assertEquals("text/plain · 42 chars (redacted)", PhoneControlRouter.redactMetadata("text/plain", 42))
    }

    @Test
    fun `forTool and policyCategoryForTool stay unified and report honest observation costs`() {
        val pairs = listOf(
            Triple("phone_launch", null, false to false) to PhonePolicyCategory.AppLaunch,
            Triple("phone_launch", null, true to false) to PhonePolicyCategory.IntentLaunch,
            Triple("phone_launch", null, true to true) to PhonePolicyCategory.ForegroundQuery,
            Triple("phone_open", null, true to false) to PhonePolicyCategory.IntentLaunch,
            Triple("phone_open", null, false to false) to PhonePolicyCategory.AppLaunch,
            Triple("phone_clipboard", "get", false to false) to PhonePolicyCategory.ClipboardRead,
            Triple("phone_clipboard", "set", false to false) to PhonePolicyCategory.ClipboardWrite,
        )
        pairs.forEach { (input, expectedCategory) ->
            val (tool, action, flags) = input
            val spec = PhoneCapabilityMatrix.forTool(tool, action, hasIntent = flags.first, resolveOnly = flags.second)
            assertNotNull("Expected spec for $input", spec)
            assertEquals(expectedCategory, spec!!.policyCategory)
            assertEquals(expectedCategory, PhoneCapabilityMatrix.policyCategoryForTool(tool, action, hasIntent = flags.first, resolveOnly = flags.second))
            assertEquals(0, spec.cost.agentObservations)
        }
        assertEquals(1, PhoneCapabilityMatrix.byId("phone_tap")!!.cost.agentObservations)
        assertEquals(1, PhoneCapabilityMatrix.byId("phone_type")!!.cost.agentObservations)
        assertEquals(1, PhoneCapabilityMatrix.byId("phone_key")!!.cost.agentObservations)
    }
}
