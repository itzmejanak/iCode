package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateSurfaceRulesTest {
    private fun release(version: String, required: Boolean = false) = UpdateCheck.Available(version, "https://example.invalid/$version.apk", "abc", required)

    @Test fun `no update is no offer`() {
        listOf(UpdateCheck.Idle, UpdateCheck.Checking, UpdateCheck.UpToDate, UpdateCheck.Failed("offline"), UpdateCheck.Failed("offline", release("1.6.0")))
            .forEach { assertNull(UpdateSurfaceRules.standing(it)) }
    }

    @Test fun `an offer put away stays in Settings, and a newer one shows again`() {
        val away = WebState(update = release("1.6.0"), dismissedUpdateVersion = "1.6.0")
        assertNull(UpdateSurfaceRules.visible(away))
        assertNotNull(UpdateSurfaceRules.standing(away.update))
        assertEquals("1.6.1", UpdateSurfaceRules.visible(away.copy(update = release("1.6.1")))?.versionName)
    }

    @Test fun `what has to be, or is on its way, always shows`() {
        fun offer(update: UpdateCheck) = UpdateSurfaceRules.visible(WebState(update = update, dismissedUpdateVersion = "1.6.0"))?.let { it.tone to it.badgeLabel }
        assertEquals(UpdateOfferTone.Required to "REQUIRED", offer(release("1.6.0", required = true)))
        assertEquals(UpdateOfferTone.Downloading to "62%", offer(UpdateCheck.Downloading("1.6.0", 62, 100, "https://example.invalid/a.apk", "abc", false)))
        assertEquals(UpdateOfferTone.Ready to "INSTALL", offer(UpdateCheck.ReadyToInstall("1.6.0", "/tmp/a.apk", "https://example.invalid/a.apk", "abc", false)))
    }
}
