package dev.icode.mobile.data.phone

import dev.icode.mobile.domain.phone.DeviceSettingsRequest
import dev.icode.mobile.domain.phone.DeviceSettingsResult
import dev.icode.mobile.domain.phone.MediaQueryResult
import dev.icode.mobile.domain.phone.MediaRequest
import dev.icode.mobile.domain.phone.NotificationRequest
import dev.icode.mobile.domain.phone.NotificationResult
import dev.icode.mobile.domain.phone.PackageOpRequest
import dev.icode.mobile.domain.phone.PackageOpResult

/**
 * Cohesive extension surface for P1/P2 Android system capabilities (Settings, Notifications,
 * Media/Files, Package Ops) owned by [PhoneCoordinator] so `AndroidPhoneControl` stays compact.
 */
internal interface PhoneDeviceServices {
    suspend fun settings(request: DeviceSettingsRequest): DeviceSettingsResult
    suspend fun notifications(request: NotificationRequest): NotificationResult
    suspend fun media(request: MediaRequest): MediaQueryResult
    suspend fun packageOp(request: PackageOpRequest): PackageOpResult
}
