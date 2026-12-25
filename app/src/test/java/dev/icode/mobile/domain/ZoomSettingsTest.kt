package dev.icode.mobile.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class ZoomSettingsTest {

    @Test
    fun `clamp bounds each surface and resets non-finite values to 1`() {
        assertEquals(ZoomSettings.MIN_SCALE, ZoomSettings.clamp(ZoomSurface.Chat, 0.1f), 0.0001f)
        assertEquals(ZoomSettings.MAX_SCALE, ZoomSettings.clamp(ZoomSurface.Diff, 9.0f), 0.0001f)
        assertEquals(ZoomSettings.FLOATING_MIN_SCALE, ZoomSettings.clamp(ZoomSurface.FloatingChat, 0.4f), 0.0001f)
        assertEquals(ZoomSettings.FLOATING_MAX_SCALE, ZoomSettings.clamp(ZoomSurface.FloatingChat, 3.0f), 0.0001f)
        assertEquals(1f, ZoomSettings.clamp(ZoomSurface.Markdown, Float.NaN), 0.0001f)
        assertEquals(1f, ZoomSettings.clamp(ZoomSurface.Chat, Float.POSITIVE_INFINITY), 0.0001f)
    }

    @Test
    fun `snapped rounds cleanly to 2 decimals and updates only the requested surface`() {
        assertEquals(1.23f, ZoomSettings.snapped(ZoomSurface.Chat, 1.234f), 0.0001f)
        val updated = ZoomSettings().with(ZoomSurface.FloatingChat, 1.356f)
        assertEquals(1.36f, updated.floatingChat, 0.0001f)
        assertEquals(1f, updated.chat, 0.0001f)
        assertEquals(1f, updated.diff, 0.0001f)
        assertEquals(1f, updated.markdown, 0.0001f)
    }

    @Test
    fun `terminal pinch steps stay within font size limits and always move at least 1 sp`() {
        assertEquals(14, TerminalZoomRules.stepFontSizeSp(13, 1.05f))
        assertEquals(12, TerminalZoomRules.stepFontSizeSp(13, 0.95f))
        assertEquals(16, TerminalZoomRules.stepFontSizeSp(13, 1.25f))
        assertEquals(SettingLimits.fontSizesSp.last, TerminalZoomRules.stepFontSizeSp(SettingLimits.fontSizesSp.last, 1.5f))
        assertEquals(SettingLimits.fontSizesSp.first, TerminalZoomRules.stepFontSizeSp(SettingLimits.fontSizesSp.first, 0.5f))
        assertEquals(13, TerminalZoomRules.stepFontSizeSp(13, 1f))
        assertEquals(13, TerminalZoomRules.stepFontSizeSp(13, Float.NaN))
    }
}
