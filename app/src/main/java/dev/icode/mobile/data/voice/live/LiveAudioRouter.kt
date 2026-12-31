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
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

/**
 * Manages `MODE_IN_COMMUNICATION` audio routing for live voice sessions (#80):
 * selects Bluetooth headset -> wired/USB headset -> speakerphone (never silently trapping audio on
 * the quiet earpiece), tracks live plug/unplug changes via [AudioDeviceCallback], and notifies
 * [onBecomingNoisy] when headphones disconnect, and [onCall] when a phone call begins or ends (API 31+).
 */
internal class LiveAudioRouter(
    context: Context,
    private val onBecomingNoisy: () -> Unit = {},
    private val onCall: (Boolean) -> Unit = {},
) : AutoCloseable {
    private val app = context.applicationContext
    private val audioManager = app.getSystemService(AudioManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var previousSpeakerphone: Boolean = false
    private var active = false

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

    @get:RequiresApi(Build.VERSION_CODES.S)
    private val modes by lazy { AudioManager.OnModeChangedListener { mode -> onCall(mode in CALLS) } }

    fun start() {
        synchronized(lock) {
            if (active) return
            active = true
            @Suppress("DEPRECATION")
            previousSpeakerphone = runCatching { audioManager.isSpeakerphoneOn }.getOrDefault(false)
            if (audioManager.mode in CALLS) onCall(true)
            runCatching { audioManager.mode = AudioManager.MODE_IN_COMMUNICATION }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) runCatching { audioManager.addOnModeChangedListener(app.mainExecutor, modes) }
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
        applyBestRoute()
    }

    private fun applyBestRoute() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) selectRoute() else selectLegacyRoute()
    }

    override fun close() {
        synchronized(lock) {
            if (!active) return
            active = false
            runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
            runCatching { app.unregisterReceiver(noisyReceiver) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) runCatching { audioManager.removeOnModeChangedListener(modes) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { audioManager.clearCommunicationDevice() }
            } else {
                @Suppress("DEPRECATION")
                runCatching { audioManager.isSpeakerphoneOn = previousSpeakerphone }
            }
            // Gives back only what this app asked for; another's, as a call's, stays.
            runCatching { audioManager.mode = AudioManager.MODE_NORMAL }
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun selectRoute() {
        val devices = runCatching { audioManager.availableCommunicationDevices }.getOrDefault(emptyList())
        val chosen = devices.firstOrNull { it.type in BLUETOOTH_TYPES }
            ?: devices.firstOrNull { it.type in WIRED_TYPES }
            ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            ?: return
        runCatching { audioManager.setCommunicationDevice(chosen) }
    }

    @Suppress("DEPRECATION")
    private fun selectLegacyRoute() {
        val outputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrDefault(emptyArray())
        runCatching { audioManager.isSpeakerphoneOn = outputs.none { it.type in BLUETOOTH_TYPES || it.type in WIRED_TYPES } }
    }

    private companion object {
        /** It rings, or the user is on the phone. */
        val CALLS = setOf(AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL)
        val BLUETOOTH_TYPES = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)
        val WIRED_TYPES = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET)
    }
}
