package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateSurfaceRulesTest {
    @Test
    fun `idle checking up to date and failed produce no standing offer`() {
        assertNull(UpdateSurfaceRules.standing(UpdateCheck.Idle))
        assertNull(UpdateSurfaceRules.standing(UpdateCheck.Checking))
        assertNull(UpdateSurfaceRules.standing(UpdateCheck.UpToDate))
        assertNull(UpdateSurfaceRules.standing(UpdateCheck.Failed("offline")))
    }

    @Test
    fun `optional update is dismissible per version and re-surfaces for newer release`() {
        val available = UpdateCheck.Available("0.8.1", "https://example.invalid/0.8.1.apk", "abc", required = false)
        val initial = UpdateSurfaceRules.visible(WebState(update = available))
        assertNotNull(initial)
        assertEquals(UpdateOfferTone.Optional, initial!!.tone)
        assertEquals("0.8.1", initial.badgeLabel)
        assertTrue(initial.dismissible)

        val dismissed = WebState(update = available, dismissedUpdateVersion = "0.8.1")
        assertNull("Dismissed optional version hides ambient chip", UpdateSurfaceRules.visible(dismissed))
        assertNotNull("Dismissed optional version stays visible in Settings", UpdateSurfaceRules.standing(dismissed.update))

        val newer = UpdateCheck.Available("0.8.2", "https://example.invalid/0.8.2.apk", "def", required = false)
        val surfaced = UpdateSurfaceRules.visible(WebState(update = newer, dismissedUpdateVersion = "0.8.1"))
        assertNotNull("Newer version re-surfaces even after earlier dismissal", surfaced)
        assertEquals("0.8.2", surfaced!!.versionName)
    }

    @Test
    fun `required update stays non-dismissible with required tone and label`() {
        val required = UpdateCheck.Available("0.9.0", "https://example.invalid/0.9.0.apk", "abc", required = true)
        val offer = UpdateSurfaceRules.visible(WebState(update = required, dismissedUpdateVersion = "0.9.0"))
        assertNotNull(offer)
        assertEquals(UpdateOfferTone.Required, offer!!.tone)
        assertEquals("REQUIRED", offer.badgeLabel)
        assertFalse(offer.dismissible)
    }

    @Test
    fun `downloading and ready states always surface with progress and install actions`() {
        val downloading = UpdateCheck.Downloading("0.8.1", 62L, 100L, "https://example.invalid/a.apk", "abc", required = false)
        val dlOffer = UpdateSurfaceRules.visible(WebState(update = downloading, dismissedUpdateVersion = "0.8.1"))
        assertNotNull(dlOffer)
        assertEquals(UpdateOfferTone.Downloading, dlOffer!!.tone)
        assertEquals("62%", dlOffer.badgeLabel)
        assertEquals(0.62f, dlOffer.progress!!, 0.001f)
        assertEquals("Open Downloads", dlOffer.primaryLabel)

        val ready = UpdateCheck.ReadyToInstall("0.8.1", "/tmp/0.8.1.apk", "https://example.invalid/a.apk", "abc", required = false)
        val readyOffer = UpdateSurfaceRules.visible(WebState(update = ready, dismissedUpdateVersion = "0.8.1"))
        assertNotNull(readyOffer)
        assertEquals(UpdateOfferTone.Ready, readyOffer!!.tone)
        assertEquals("INSTALL", readyOffer.badgeLabel)
        assertEquals("Install update", readyOffer.primaryLabel)
    }

    @Test
    fun `autoPrompt shows optional once per version and re-prompts for newer release`() {
        val v1 = UpdateCheck.Available("1.1.0", "https://example.invalid/1.1.0.apk", "aaa", required = false)
        assertNotNull(UpdateSurfaceRules.autoPrompt(WebState(update = v1), null, null, -1, 0))
        assertNull(UpdateSurfaceRules.autoPrompt(WebState(update = v1, promptedUpdateVersion = "1.1.0"), null, null, -1, 1))
        assertNull(UpdateSurfaceRules.autoPrompt(WebState(update = v1, dismissedUpdateVersion = "1.1.0"), null, null, -1, 1))

        val v2 = UpdateCheck.Available("1.1.1", "https://example.invalid/1.1.1.apk", "bbb", required = false)
        val prompted = UpdateSurfaceRules.autoPrompt(WebState(update = v2, promptedUpdateVersion = "1.1.0"), null, null, -1, 1)
        assertNotNull(prompted)
        assertEquals("1.1.1", prompted!!.versionName)
    }

    @Test
    fun `autoPrompt snoozes required per session watches active download and prompts ready once`() {
        val required = UpdateCheck.Available("1.2.0", "https://example.invalid/1.2.0.apk", "ccc", required = true)
        assertNotNull(UpdateSurfaceRules.autoPrompt(WebState(update = required), null, null, -1, 0))
        assertNull(UpdateSurfaceRules.autoPrompt(WebState(update = required), null, null, 0, 0))
        assertNotNull(UpdateSurfaceRules.autoPrompt(WebState(update = required), null, null, 0, 1))

        val downloading = UpdateCheck.Downloading("1.2.0", 30L, 100L, "https://example.invalid/1.2.0.apk", "ccc", required = true)
        assertNull(UpdateSurfaceRules.autoPrompt(WebState(update = downloading), null, null, -1, 1))
        assertNotNull(UpdateSurfaceRules.autoPrompt(WebState(update = downloading), null, "1.2.0", -1, 1))

        val ready = UpdateCheck.ReadyToInstall("1.2.0", "/tmp/1.2.0.apk", "https://example.invalid/1.2.0.apk", "ccc", required = false)
        val web = WebState(update = ready, promptedUpdateVersion = "1.2.0", dismissedUpdateVersion = "1.2.0")
        assertNotNull(UpdateSurfaceRules.autoPrompt(web, promptedReadyVersion = null, watchingDownloadVersion = null, snoozedRequiredSession = -1, currentSession = 1))
        assertNull(UpdateSurfaceRules.autoPrompt(web, promptedReadyVersion = "1.2.0", watchingDownloadVersion = null, snoozedRequiredSession = -1, currentSession = 1))
    }
}
