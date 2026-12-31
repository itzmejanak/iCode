package dev.icode.mobile.domain.phone

import dev.icode.mobile.domain.AssistantApproval
import dev.icode.mobile.domain.AssistantCall
import dev.icode.mobile.domain.AssistantPause
import dev.icode.mobile.domain.AssistantState
import dev.icode.mobile.domain.AssistantToolKind
import dev.icode.mobile.domain.AssistantTurn
import dev.icode.mobile.domain.PearState
import dev.icode.mobile.domain.voice.Heard
import dev.icode.mobile.domain.voice.VoiceFrom
import dev.icode.mobile.domain.voice.VoiceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the agent goes, what it refuses, and what shows over other apps (docs/voice-and-phone-control.md). */
class PhoneRulesTest {
    private val apps = listOf(
        PhonePlaces.App("WhatsApp", "com.whatsapp", "com.whatsapp.Main"),
        PhonePlaces.App("WhatsApp Business", "com.whatsapp.w4b", "com.whatsapp.w4b.Main"),
        PhonePlaces.App("Settings", "com.android.settings", "com.android.settings.Settings"),
        PhonePlaces.App("Google Maps", "com.google.android.apps.maps", "Maps"),
    )

    @Test fun `an app is found by its name, exactly, by its start, or within it, and several alike are said`() {
        assertEquals("com.whatsapp", (PhonePlaces.app("whatsapp", apps) as PhonePlaces.Found.One).value.packageName)
        assertEquals("com.google.android.apps.maps", (PhonePlaces.app("Maps", apps) as PhonePlaces.Found.One).value.packageName)
        assertEquals("com.android.settings", (PhonePlaces.app("com.android.settings", apps) as PhonePlaces.Found.One).value.packageName)
        assertEquals(listOf("WhatsApp", "WhatsApp Business"), (PhonePlaces.app("whats", apps) as PhonePlaces.Found.Several).names)
        assertEquals(PhonePlaces.Found.None, PhonePlaces.app("Telegram", apps))
        assertEquals(PhonePlaces.Found.None, PhonePlaces.app("  ", apps))
    }

    @Test fun `the bubble is put away by the user, not by an app that is still starting`() {
        assertFalse("nothing is known yet", PhoneAccess().bubbleAway)
        assertFalse(PhoneAccess(service = true, bubble = true).bubbleAway)
        assertTrue(PhoneAccess(service = true, bubble = false).bubbleAway)
        assertTrue("in iCode it can be put away too", PhoneAccess(bubble = false).bubbleAway)
    }

    @Test fun `only phone control lets the bubble leave iCode`() {
        assertTrue(PhoneAccess(service = true, bubble = true).overApps)
        assertFalse(PhoneAccess(service = false, bubble = true).overApps)
        assertFalse(PhoneAccess(service = true, bubble = false).overApps)
        assertFalse(PhoneAccess(service = true).overApps)
    }

    @Test fun `a Settings page is opened by its name or a word for it, and Accessibility is not one`() {
        assertEquals("android.settings.WIFI_SETTINGS", PhonePlaces.settings("wifi")?.action)
        assertEquals("android.settings.WIFI_SETTINGS", PhonePlaces.settings("Wi-Fi settings")?.action)
        assertEquals("android.settings.DISPLAY_SETTINGS", PhonePlaces.settings("brightness")?.action)
        assertEquals("android.settings.BLUETOOTH_SETTINGS", PhonePlaces.settings("Bluetooth")?.action)
        assertNull(PhonePlaces.settings("Accessibility"))
        assertTrue(PhonePlaces.SETTINGS.none { it.action.contains("ACCESSIBILITY") })
    }

    @Test fun `links open for the web, calls, messages, mail, maps and stores, never a file or an intent`() {
        listOf("https://example.com", "tel:+15551234", "sms:+15551234", "mailto:a@b.c", "geo:0,0?q=cafe", "market://details?id=x").forEach { assertTrue(it, PhonePlaces.linkAllowed(it)) }
        listOf("file:///sdcard/a.txt", "intent://x#Intent;end", "content://x", "javascript:alert(1)").forEach { assertFalse(it, PhonePlaces.linkAllowed(it)) }
    }

    /** A screen of rows that tap; a label in [headings] is a heading that does nothing. */
    private fun screen(app: String, title: String? = null, vararg labels: String, headings: Set<String> = emptySet()) = PhoneScreen(
        id = 1, app = app, title = title, keyboard = false,
        elements = labels.mapIndexed { index, label ->
            PhoneElement(index + 1, "item", label, emptyList(), if (label in headings) emptySet() else setOf(PhoneAbility.Tap), PhoneBounds(0, 0, 1, 1), app, listOf(0, index))
        },
    )

    @Test fun `iCode approval prompts, permission dialogs, the installer and Settings' Accessibility are the user's alone while normal iCode UI is operable`() {
        val own = "dev.icode.mobile"
        assertNull(PhoneRefusals.refusal(screen(own, "iCode", "Explorer", "Terminal", "Settings"), null, own))
        assertTrue(PhoneRefusals.refusal(screen(own, "iCode", "Deny", "Allow"), null, own)!!.contains("approval"))
        assertTrue(PhoneRefusals.refusal(screen(own, "iCode", "Allow"), screen(own, "iCode", "Allow").elements[0], own)!!.contains("approval"))
        assertTrue(PhoneRefusals.refusal(screen("com.google.android.permissioncontroller", null, "Allow"), null, own)!!.contains("permission dialog"))
        assertTrue(PhoneRefusals.refusal(screen("com.android.packageinstaller", null, "Install"), null, own)!!.contains("Installing"))
        val settings = screen("com.android.settings", "Settings", "Network & internet", "Accessibility", "Display")
        assertNull(PhoneRefusals.refusal(settings, settings.elements[0], own))
        assertTrue(PhoneRefusals.refusal(settings, settings.elements[1], own)!!.contains("Accessibility settings"))
        val inside = screen("com.android.settings", "Settings", "Navigate up", "Accessibility", "iCode assistant", headings = setOf("Accessibility"))
        assertTrue(PhoneRefusals.refusal(inside, inside.elements[2], own)!!.contains("Accessibility settings"))
        assertNull(PhoneRefusals.refusal(screen("com.whatsapp", "WhatsApp", "Send"), null, own))
        // Coordinate actions enforce the same refusals on permission dialogs, iCode approval prompts, and Accessibility settings.
        val perm = screen("com.google.android.permissioncontroller", null, "Allow")
        assertTrue(PhoneRefusals.refusalAt(perm, 0, 0, own)!!.contains("permission dialog"))
        assertTrue(PhoneRefusals.refusalAt(settings, 0, 0, own) == null)
        assertTrue(PhoneRefusals.refusalAt(inside, 0, 0, own)!!.contains("Accessibility settings"))
        assertTrue(PhoneRefusals.refusalForScreen(screen(own, "iCode", "Deny", "Allow Once"), own)!!.contains("approval"))
        assertNull(PhoneRefusals.refusalForScreen(screen(own, "iCode", "Explorer", "main.kt"), own))
    }

    @Test fun `a swipe that scrolls down moves the finger up, across the middle, and typed text is quoted for the shell`() {
        assertEquals(PhoneSwipes.Stroke(500, 1600, 500, 400), PhoneSwipes.across(1000, 2000, PhoneDirection.Down))
        assertEquals(PhoneSwipes.Stroke(500, 400, 500, 1600), PhoneSwipes.across(1000, 2000, PhoneDirection.Up))
        assertEquals(PhoneSwipes.Stroke(800, 1000, 200, 1000), PhoneSwipes.across(1000, 2000, PhoneDirection.Right))
        assertEquals("'on%smy%sway'", PhoneSwipes.inputText("on my way"))
        assertEquals("'it'\\''s'", PhoneSwipes.inputText("it's"))
        val box = PhoneBounds(48, 1779, 1032, 2166)
        val innerDown = PhoneSwipes.inside(box, PhoneDirection.Down)
        assertTrue(innerDown.y1 > innerDown.y2 && innerDown.y1 < box.bottom && innerDown.y2 > box.top)
        val innerRight = PhoneSwipes.inside(box, PhoneDirection.Right)
        assertTrue(innerRight.x1 > innerRight.x2 && innerRight.x1 < box.right && innerRight.x2 > box.left)
        val (p1, p2) = PhoneSwipes.pinch(500, 1000, scale = 2.0f, width = 1080, height = 2400)
        assertTrue(p1.x2 < p1.x1 && p2.x2 > p2.x1)
        val (sx, sy) = PhoneSwipes.sliderPoint(PhoneBounds(100, 200, 500, 240), 0.5f)
        assertEquals(300, sx)
        assertEquals(220, sy)
    }

    @Test fun `a picture is at most 1280 on its longest side, and its points map back to the screen`() {
        assertEquals(0.5f, PhoneShot.scaleFor(1080, 2560), 0f)
        assertEquals(1f, PhoneShot.scaleFor(720, 1280), 0f)
        assertEquals(400 to 1000, PhoneShot(ByteArray(0), 540, 1280, 0.5f).onScreen(200, 500))
    }

    private val call = AssistantCall("c1", "phone_tap", "{}", "Tap [3]", AssistantToolKind.Change)

    private val quiet = VoiceState()

    private fun of(assistant: AssistantState, access: PhoneAccess, ground: PearGround = PearGround.Abroad, voice: VoiceState = quiet, looking: Boolean = false) =
        PhoneOverlay.of(assistant, voice, access, ground, looking)

    @Test fun `the bubble is out unless put away or where the chat or the set-up is, and the glow shows while a turn acts on the phone`() {
        val on = PhoneAccess(service = true, bubble = true)
        val idle = AssistantState()
        assertEquals(PhoneOverlay(bubble = true, glow = PhoneOverlay.Glow.Off, look = PearState.Idle, working = false, asking = false, step = null), of(idle, on))
        assertTrue("in iCode as over other apps", of(idle, on, ground = PearGround.Page).bubble)
        assertTrue("and there without phone control", of(idle, PhoneAccess(bubble = true), ground = PearGround.Page).bubble)
        listOf(PearGround.Chat, PearGround.SetUp).forEach { assertFalse(it.name, of(idle, on, ground = it).bubble) }
        assertFalse("not before its switch is read", of(idle, PhoneAccess(service = true)).bubble)
        val acting = AssistantState(turn = AssistantTurn("/w/app", "app", "s1", "Tap [3]", onPhone = true))
        assertEquals(PhoneOverlay.Glow.On, of(acting, on).glow)
        val waiting = acting.copy(approval = AssistantApproval(call, "Tap [3]"))
        assertEquals(PhoneOverlay.Glow.Off, of(waiting, on).glow)
        assertTrue(of(waiting, on).asking)
        // The user looking at the panel holds the turn's next act: nothing glows, as while a question waits.
        assertEquals(PhoneOverlay.Glow.Off, of(acting, on, looking = true).glow)
        assertFalse(of(acting, on, looking = true).asking)
        assertTrue(of(acting.copy(pause = AssistantPause(AssistantPause.Kind.HandOver, "Type the password")), on).asking)
        val workspaceTurn = AssistantState(turn = AssistantTurn("/w/app", "app", "s1", "Thinking…"))
        assertEquals(PhoneOverlay.Glow.Off, of(workspaceTurn, on).glow)
        // Put away: the glow goes with the bubble.
        val away = on.copy(bubble = false)
        assertFalse(of(acting, away).bubble)
        assertEquals(PhoneOverlay.Glow.Off, of(acting, away).glow)
    }

    @Test fun `the bubble shows the agent's activity before the microphone's, and listening only while it listens`() {
        val on = PhoneAccess(service = true, bubble = true)
        val idle = AssistantState()
        val thinking = AssistantState(turn = AssistantTurn("/w/app", "app", "s1", "Thinking…"))
        val acting = AssistantState(turn = AssistantTurn("/w/app", "app", "s1", "Tap [3]", onPhone = true))
        val listening = VoiceState(heard = Heard(1, VoiceFrom.Bubble, "turn on", final = false))
        assertEquals(PearState.Idle, of(idle, on).look)
        assertEquals(PearState.Thinking, of(thinking, on).look)
        assertEquals(PearState.Acting, of(acting, on).look)
        assertEquals(PearState.Speaking, of(acting, on, voice = VoiceState(speaking = true)).look)
        assertEquals(PearState.Listening, of(acting, on, voice = listening).look)
        // The chat's microphone is not the bubble's; a hearing over is not listening.
        assertEquals(PearState.Idle, of(idle, on, voice = VoiceState(heard = Heard(1, VoiceFrom.Chat, "hi", final = false))).look)
        assertEquals(PearState.Idle, of(idle, on, voice = VoiceState(heard = Heard(1, VoiceFrom.Bubble, "hi", final = true))).look)
        assertTrue(of(thinking, on).working)
    }
}
