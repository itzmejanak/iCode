package dev.icode.mobile.data.voice

import android.media.AudioManager
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.icode.mobile.data.voice.live.AudioDspStatus
import dev.icode.mobile.data.voice.live.FullDuplexAudioSession
import dev.icode.mobile.data.voice.live.LiveAudioRouter
import dev.icode.mobile.data.voice.local.SmartTurnNative
import dev.icode.mobile.domain.voice.PcmRingBuffer
import dev.icode.mobile.domain.voice.VoiceMetrics
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Phase 1 real-device verification on physical Android 14 hardware (#80):
 * 1. `sherpa-onnx` + `libonnxruntime.so` + `libicodeturn.so` load cleanly (ARM64, 16 KB aligned).
 * 2. `LiveAudioRouter` enters `MODE_IN_COMMUNICATION` (`MODIFY_AUDIO_SETTINGS` fixes V-10).
 * 3. `FullDuplexAudioSession` captures 30 x 32 ms frames at `THREAD_PRIORITY_URGENT_AUDIO`
 *    with 600 ms pre-roll ring buffer and logs P50/P90/P95 frame interval jitter.
 */
@RunWith(AndroidJUnit4::class)
class FullDuplexAudioDeviceTest {

    @Test
    fun nativeLibsLoadCommunicationModeAppliesAndFullDuplexCapturesPreRoll(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val audioManager = context.getSystemService(AudioManager::class.java)

        // 1. Verify native libraries load cleanly on ARM64.
        System.loadLibrary("onnxruntime")
        System.loadLibrary("sherpa-onnx-jni")
        assertTrue("libicodeturn.so must load cleanly", SmartTurnNative.ensureLoaded())
        Log.i(TAG, "Native libs loaded: onnxruntime, sherpa-onnx-jni, icodeturn")

        // 2. Verify MODIFY_AUDIO_SETTINGS enables MODE_IN_COMMUNICATION (V-10).
        val router = LiveAudioRouter(context)
        val route = router.start()
        try {
            delay(100)
            val mode = audioManager.mode
            Log.i(TAG, "AudioManager mode=$mode route=$route (MODE_IN_COMMUNICATION=${AudioManager.MODE_IN_COMMUNICATION})")
            assertEquals("LiveAudioRouter must enter MODE_IN_COMMUNICATION (V-10)", AudioManager.MODE_IN_COMMUNICATION, mode)

            // 3. Verify persistent URGENT_AUDIO capture + 600 ms pre-roll ring buffer.
            var dsp = AudioDspStatus(aec = false, ns = false, agc = false)
            val session = FullDuplexAudioSession(context, onDsp = { if (it.aec || it.ns || it.agc) dsp = it })
            val intervalsMs = mutableListOf<Long>()
            var lastNs = 0L
            var frames = 0
            withTimeout(6_000) {
                session.captureFrames().take(30).collect { frame ->
                    frames++
                    if (lastNs != 0L) intervalsMs += (frame.timestampNs - lastNs) / 1_000_000L
                    lastNs = frame.timestampNs
                }
            }
            val preRoll = session.snapshotPreRoll()
            val stats = VoiceMetrics.percentile(intervalsMs)!!
            Log.i(
                TAG,
                "FULL_DUPLEX frames=$frames preRollSamples=${preRoll.size} " +
                    "interval(n=${stats.count}):p50=${stats.p50}ms,p90=${stats.p90}ms,p95=${stats.p95}ms " +
                    "dsp=aec:${dsp.aec},ns:${dsp.ns},agc:${dsp.agc}",
            )
            assertEquals(30, frames)
            assertEquals("Pre-roll must hold 600 ms (9,600 samples) after 30 x 32 ms frames", PcmRingBuffer.DEFAULT_CAPACITY_SAMPLES, preRoll.size)
        } finally {
            router.close()
        }
        Log.i(TAG, "After router.close(): audioMode=${audioManager.mode}")
    }

    private companion object {
        const val TAG = "FullDuplexAudioTest"
    }
}
