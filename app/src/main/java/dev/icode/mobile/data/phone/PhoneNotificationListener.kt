package dev.icode.mobile.data.phone

import android.content.Context
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Authorized Android [NotificationListenerService] backing `phone_notifications` (active only).
 * The user enables it explicitly in Android Settings › Notification access.
 */
class PhoneNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        connected.value = this
    }

    override fun onListenerDisconnected() {
        connected.compareAndSet(this, null)
    }

    override fun onDestroy() {
        connected.compareAndSet(this, null)
        super.onDestroy()
    }

    companion object {
        private val connected = MutableStateFlow<PhoneNotificationListener?>(null)
        internal val current: StateFlow<PhoneNotificationListener?> get() = connected

        fun isAccessGranted(context: Context): Boolean =
            context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
    }
}
