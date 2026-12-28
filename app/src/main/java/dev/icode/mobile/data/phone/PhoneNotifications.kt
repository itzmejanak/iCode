package dev.icode.mobile.data.phone

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.service.notification.StatusBarNotification
import dev.icode.mobile.domain.phone.ActiveNotificationEntry
import dev.icode.mobile.domain.phone.ControlLayer
import dev.icode.mobile.domain.phone.NotificationActionInfo
import dev.icode.mobile.domain.phone.NotificationActionKind
import dev.icode.mobile.domain.phone.NotificationRequest
import dev.icode.mobile.domain.phone.NotificationResult
import dev.icode.mobile.domain.phone.PhoneControlException
import dev.icode.mobile.domain.phone.PhoneErrorCode
import dev.icode.mobile.domain.phone.PhoneNotificationRules
import dev.icode.mobile.domain.phone.PhoneStepOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Active-notification reader/actor backed by [PhoneNotificationListener] (`phone_notifications`).
 * Never claims historical notification access; enforces explicit user Notification Access grant.
 */
internal class PhoneNotifications(
    context: Context,
    private val launcher: PhoneLauncher,
) {
    private val app = context.applicationContext

    suspend fun execute(request: NotificationRequest): NotificationResult = withContext(Dispatchers.Main.immediate) {
        val granted = PhoneNotificationListener.isAccessGranted(app)
        val listener = PhoneNotificationListener.current.value
        when (request.action) {
            NotificationActionKind.Status -> NotificationResult(
                accessGranted = granted,
                listenerConnected = listener != null,
                summary = if (granted && listener != null) "Notification access is active" else "Notification access is not enabled for ${app.packageName}",
                note = if (!granted) "Call action=open_access_settings and ask the user to grant Notification access." else null,
            )
            NotificationActionKind.OpenAccessSettings -> {
                runCatching { app.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { fail(PhoneErrorCode.UNAVAILABLE, "Could not open Notification access settings") }
                NotificationResult(granted, listener != null, "Opened Notification access settings for ${app.packageName}")
            }
            NotificationActionKind.List -> {
                val active = requireListener(granted, listener)
                val all = readEntries(active)
                val filtered = PhoneNotificationRules.filter(all, request)
                NotificationResult(true, true, "Listed ${filtered.size} active notification(s) (of ${all.size})", filtered, includeText = request.includeText)
            }
            NotificationActionKind.Dismiss -> dismiss(requireListener(granted, listener), request)
            NotificationActionKind.Action -> triggerAction(requireListener(granted, listener), request)
        }
    }

    private suspend fun dismiss(listener: PhoneNotificationListener, request: NotificationRequest): NotificationResult {
        val key = request.key?.trim()?.takeIf { it.isNotEmpty() }
            ?: fail(PhoneErrorCode.UNSUPPORTED_TYPE, "Provide notification key to dismiss")
        val target = listener.activeNotifications?.firstOrNull { it.key == key }
            ?: fail(PhoneErrorCode.NOT_FOUND, "Active notification not found for key")
        if (!target.isClearable || target.isOngoing) {
            fail(PhoneErrorCode.PERMISSION_DENIED, "Notification is ongoing or non-clearable")
        }
        listener.cancelNotification(key)
        delay(VERIFY_DELAY_MS)
        val stillThere = listener.activeNotifications?.any { it.key == key } == true
        if (stillThere) fail(PhoneErrorCode.VERIFY_FAILED, "Notification remained active after cancelNotification")
        return NotificationResult(true, true, "Dismissed active notification from ${target.packageName}")
    }

    private fun triggerAction(listener: PhoneNotificationListener, request: NotificationRequest): NotificationResult {
        val key = request.key?.trim()?.takeIf { it.isNotEmpty() }
            ?: fail(PhoneErrorCode.UNSUPPORTED_TYPE, "Provide notification key")
        val index = request.actionIndex
            ?: fail(PhoneErrorCode.UNSUPPORTED_TYPE, "Provide action_index")
        val sbn = listener.activeNotifications?.firstOrNull { it.key == key }
            ?: fail(PhoneErrorCode.NOT_FOUND, "Active notification not found for key")
        val action = sbn.notification.actions?.getOrNull(index)
            ?: fail(PhoneErrorCode.NOT_FOUND, "Notification action_index $index not found")
        val pending = action.actionIntent
            ?: fail(PhoneErrorCode.UNAVAILABLE, "Notification action has no executable PendingIntent")
        val inputs = action.remoteInputs
        if (request.replyText != null && !inputs.isNullOrEmpty()) {
            val fill = Intent()
            val bundle = Bundle()
            inputs.forEach { ri -> bundle.putCharSequence(ri.resultKey, request.replyText) }
            RemoteInput.addResultsToIntent(inputs, fill, bundle)
            sendPending(pending, fill)
            return NotificationResult(true, true, "Sent reply action on ${sbn.packageName} (text redacted)", note = "PendingIntent dispatched; delivery is handled asynchronously by ${sbn.packageName}.")
        }
        if (request.replyText != null) {
            fail(PhoneErrorCode.UNSUPPORTED_TYPE, "Notification action does not support RemoteInput reply")
        }
        sendPending(pending, null)
        return NotificationResult(true, true, "Triggered action \"${action.title}\" on ${sbn.packageName}", note = "PendingIntent dispatched; delivery is handled asynchronously by ${sbn.packageName}.")
    }

    private fun sendPending(pending: PendingIntent, fill: Intent?) {
        try {
            if (fill != null) pending.send(app, 0, fill) else pending.send()
        } catch (_: PendingIntent.CanceledException) {
            fail(PhoneErrorCode.UNAVAILABLE, "Notification action PendingIntent is canceled or expired")
        }
    }

    private fun readEntries(listener: PhoneNotificationListener): List<ActiveNotificationEntry> =
        listener.activeNotifications.orEmpty().map(::toEntry)

    private fun toEntry(sbn: StatusBarNotification): ActiveNotificationEntry {
        val extras = sbn.notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.take(MAX_TEXT)
        val text = (extras?.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras?.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString()?.take(MAX_TEXT)
        val actions = sbn.notification.actions.orEmpty().mapIndexed { idx, act ->
            NotificationActionInfo(
                index = idx,
                title = act.title?.toString().orEmpty().ifBlank { "Action $idx" },
                supportsReply = !act.remoteInputs.isNullOrEmpty(),
            )
        }
        return ActiveNotificationEntry(
            key = sbn.key,
            packageName = sbn.packageName,
            appLabel = launcher.label(sbn.packageName),
            postTimeMs = sbn.postTime,
            title = title,
            text = text,
            ongoing = sbn.isOngoing,
            clearable = sbn.isClearable,
            actions = actions,
        )
    }

    private fun requireListener(granted: Boolean, listener: PhoneNotificationListener?): PhoneNotificationListener {
        if (!granted) {
            throw PhoneControlException(
                PhoneStepOutcome.Error(
                    code = PhoneErrorCode.PERMISSION_DENIED,
                    message = "Notification access is not enabled for ${app.packageName}",
                    layer = ControlLayer.Internal,
                    recovery = "Call phone_notifications with action=open_access_settings and ask the user to grant access",
                ),
            )
        }
        if (listener == null) {
            fail(PhoneErrorCode.UNAVAILABLE, "Notification listener is granted but not currently bound")
        }
        return listener
    }

    private fun fail(code: PhoneErrorCode, message: String): Nothing =
        throw PhoneControlException(PhoneStepOutcome.Error(code, message, ControlLayer.Internal))

    private companion object {
        const val MAX_TEXT = 240
        const val VERIFY_DELAY_MS = 250L
    }
}
