package dev.icode.mobile.domain.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for `phone_settings` validation, scaling, and formatted snapshot output. */
class PhoneSettingsTest {
    @Test fun `validation checks volume, brightness, and auto-rotate arguments`() {
        assertNull(PhoneSettingsRules.validate(DeviceSettingsRequest(DeviceSettingsAction.Get)))
        assertNull(PhoneSettingsRules.validate(DeviceSettingsRequest(DeviceSettingsAction.SetVolume, stream = AudioStreamKind.Music, percent = 50)))
        assertEquals(PhoneErrorCode.UNSUPPORTED_TYPE, PhoneSettingsRules.validate(DeviceSettingsRequest(DeviceSettingsAction.SetVolume, stream = null, percent = 50))!!.code)
        assertEquals(PhoneErrorCode.UNSUPPORTED_TYPE, PhoneSettingsRules.validate(DeviceSettingsRequest(DeviceSettingsAction.SetVolume, stream = AudioStreamKind.Music, percent = 120))!!.code)
        assertEquals(PhoneErrorCode.UNSUPPORTED_TYPE, PhoneSettingsRules.validate(DeviceSettingsRequest(DeviceSettingsAction.SetBrightness))!!.code)
        assertNull(PhoneSettingsRules.validate(DeviceSettingsRequest(DeviceSettingsAction.SetBrightness, percent = 40)))
        assertNull(PhoneSettingsRules.validate(DeviceSettingsRequest(DeviceSettingsAction.SetBrightness, auto = true)))
        assertEquals(PhoneErrorCode.UNSUPPORTED_TYPE, PhoneSettingsRules.validate(DeviceSettingsRequest(DeviceSettingsAction.SetAutoRotate))!!.code)
        assertNull(PhoneSettingsRules.validate(DeviceSettingsRequest(DeviceSettingsAction.SetAutoRotate, enabled = false)))
    }

    @Test fun `brightness and volume conversions round-trip within bounds`() {
        assertEquals(1, PhoneSettingsRules.percentToRawBrightness(0))
        assertEquals(255, PhoneSettingsRules.percentToRawBrightness(100))
        assertEquals(100, PhoneSettingsRules.rawBrightnessToPercent(255))
        assertEquals(0, PhoneSettingsRules.percentToVolumeIndex(0, 15))
        assertEquals(15, PhoneSettingsRules.percentToVolumeIndex(100, 15))
        assertEquals(53, PhoneSettingsRules.volumeIndexToPercent(8, 15))
    }

    @Test fun `snapshot format reports battery, display, audio, and WRITE_SETTINGS honesty`() {
        val snap = DeviceStateSnapshot(
            batteryPercent = 82, charging = true, pluggedType = "usb", batteryTempC = 32.5f,
            powerSaveMode = false, screenInteractive = true, brightnessPercent = 45, autoBrightness = false,
            autoRotate = true, rotationDegrees = 0, ringerMode = "normal",
            volumesPercent = mapOf("music" to 60, "ring" to 80), airplaneMode = false, wifiEnabled = true,
            canWriteSettings = false, displayWidthPx = 1080, displayHeightPx = 2436, displayRefreshHz = 120f,
        ).format()
        assertTrue(snap.contains("battery: 82% (charging · usb)"))
        assertTrue(snap.contains("display: 1080x2436 @ 120Hz (rotation 0°)"))
        assertTrue(snap.contains("can_write_settings: false"))
        assertTrue(snap.contains("music=60%"))
    }
}
