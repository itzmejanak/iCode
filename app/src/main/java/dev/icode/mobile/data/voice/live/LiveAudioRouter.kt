package dev.icode.mobile.data.voice.live

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import dev.icode.mobile.domain.voice.LiveAudioRoute

/**
 * Manages `MODE_IN_COMMUNICATION` audio routing for live voice sessions (#80):
 * selects Bluetooth headset -> wired/USB headset -> speakerphone (never silently trapping audio on
 * the quiet earpiece), tracks live plug/unplug changes via [AudioDeviceCallback], and notifies
 * [onBecomingNoisy] when headphones disconnect.
 */
internal class LiveAudioRouter(
    context: Context,
    private val onRouteChanged: (LiveAudioRoute) -> Unit = {},
    private val onBecomingNoisy: () -> Unit = {},
) : AutoCloseable {
    private val app = context.applicationContext
    private val audioManager = app.getSystemService(AudioManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var previousMode: Int = AudioManager.MODE_NORMAL
    private var previousSpeakerphone: Boolean = false
    private var active = false
    private var lastRoute: LiveAudioRoute? = null

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            if (active) applyBestRoute()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            if (active) applyBestRoute()
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                onBecomingNoisy()
            }
        }
    }

    fun start(): LiveAudioRoute {
        synchronized(lock) {
            if (active) return lastRoute ?: LiveAudioRoute.Speaker
            active = true
            previousMode = runCatching { audioManager.mode }.getOrDefault(AudioManager.MODE_NORMAL)
            @Suppress("DEPRECATION")
            previousSpeakerphone = runCatching { audioManager.isSpeakerphoneOn }.getOrDefault(false)
            runCatching { audioManager.mode = AudioManager.MODE_IN_COMMUNICATION }
            runCatching { audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler) }
            runCatching {
                ContextCompat.registerReceiver(
                    app,
                    noisyReceiver,
                    IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
            }
        }
        return applyBestRoute()
    }

    fun applyBestRoute(): LiveAudioRoute {
        val route = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            selectApi31Route()
        } else {
            selectLegacyRoute()
        }
        val changed = synchronized(lock) {
            if (lastRoute == route) false else {
                lastRoute = route
                true
            }
        }
        if (changed) onRouteChanged(route)
        return route
    }

    override fun close() {
        synchronized(lock) {
            if (!active) return
            active = false
            lastRoute = null
            runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
            runCatching { app.unregisterReceiver(noisyReceiver) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { audioManager.clearCommunicationDevice() }
            } else {
                @Suppress("DEPRECATION")
                runCatching { audioManager.isSpeakerphoneOn = previousSpeakerphone }
            }
            runCatching { audioManager.mode = previousMode }
        }
    }

    private fun selectApi31Route(): LiveAudioRoute {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return LiveAudioRoute.Speaker
        val devices = runCatching { audioManager.availableCommunicationDevices }.getOrDefault(emptyList())
        val bt = devices.firstOrNull { it.type in BLUETOOTH_TYPES }
        val wired = devices.firstOrNull { it.type in WIRED_TYPES }
        val speaker = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        val chosen = bt ?: wired ?: speaker
        if (chosen != null) runCatching { audioManager.setCommunicationDevice(chosen) }
        return routeOf(chosen?.type)
    }

    @Suppress("DEPRECATION")
    private fun selectLegacyRoute(): LiveAudioRoute {
        val outputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrDefault(emptyArray())
        val hasBt = outputs.any { it.type in BLUETOOTH_TYPES }
        val hasWired = outputs.any { it.type in WIRED_TYPES }
        runCatching { audioManager.isSpeakerphoneOn = !hasBt && !hasWired }
        return when {
            hasBt -> LiveAudioRoute.Bluetooth
            hasWired -> LiveAudioRoute.WiredHeadset
            else -> LiveAudioRoute.Speaker
        }
    }

    internal companion object {
        private val BLUETOOTH_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
        private val WIRED_TYPES = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
        )

        fun routeOf(deviceType: Int?): LiveAudioRoute = when (deviceType) {
            in BLUETOOTH_TYPES -> LiveAudioRoute.Bluetooth
            in WIRED_TYPES -> LiveAudioRoute.WiredHeadset
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> LiveAudioRoute.Earpiece
            else -> LiveAudioRoute.Speaker
        }
    }
}
