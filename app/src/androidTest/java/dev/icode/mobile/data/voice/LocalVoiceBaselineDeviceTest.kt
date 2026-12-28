package dev.icode.mobile.data.voice

import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.icode.mobile.data.voice.live.AndroidLiveMicrophone
import dev.icode.mobile.data.voice.live.LiveAudioRouter
import dev.icode.mobile.data.voice.speech.AndroidVoice
import dev.icode.mobile.data.voice.speech.VoicePlayer
import dev.icode.mobile.data.voice.speech.VoiceRequest
import dev.icode.mobile.domain.voice.VoiceMetrics
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Phase 0 real-device baseline benchmark for Issue #80 on physical Android hardware.
 * Logs P50/P90/P95 latencies, audio DSP availability, routing, jitter, and PSS memory.
 */
@RunWith(AndroidJUnit4::class)
class LocalVoiceBaselineDeviceTest {

    @Test
    fun measurePhase0BaselineMetrics(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val aecAvail = AcousticEchoCanceler.isAvailable()
        val nsAvail = NoiseSuppressor.isAvailable()
        val agcAvail = AutomaticGainControl.isAvailable()

        val router = LiveAudioRouter(context)
        val route = router.start()
        val pssBeforeMb = (Debug.getPss() / 1024L).toInt()
        Log.i(TAG, "ENV device=${Build.MODEL} sdk=${Build.VERSION.SDK_INT} aec=$aecAvail ns=$nsAvail agc=$agcAvail route=$route pssMb=$pssBeforeMb")

        try {
            // 1. VoicePlayer (USAGE_VOICE_COMMUNICATION) first-write + fade-flush stop latencies (10 runs).
            val writeLatencies = mutableListOf<Long>()
            val flushLatencies = mutableListOf<Long>()
            val player = VoicePlayer(communication = true)
            val tone = ByteArray(960) { i -> ((i * 11) and 0x3F).toByte() }
            try {
                repeat(10) {
                    val t0 = System.nanoTime()
                    player.play(tone, 24_000)
                    writeLatencies += (System.nanoTime() - t0) / 1_000_000L
                    val f0 = System.nanoTime()
                    player.flush()
                    flushLatencies += (System.nanoTime() - f0) / 1_000_000L
                }
            } finally {
                player.close()
            }

            // 2. AndroidLiveMicrophone 16 kHz frame jitter + hardware AEC activation (20 frames).
            val jitterMs = mutableListOf<Long>()
            var micAecActive = false
            val mic = AndroidLiveMicrophone(muted = { false })
            runCatching {
                var lastNs = 0L
                withTimeout(5_000) {
                    mic.frames(16_000, onAec = { if (it) micAecActive = true }).take(21).collect {
                        val now = System.nanoTime()
                        if (lastNs != 0L) jitterMs += (now - lastNs) / 1_000_000L
                        lastNs = now
                    }
                }
            }.onFailure { err ->
                Log.w(TAG, "MIC benchmark skipped or failed: ${err.javaClass.simpleName}: ${err.message}")
            }

            // 3. AndroidVoice (USAGE_VOICE_COMMUNICATION) first-audio and cancel-stop latency (5 runs).
            val ttsFirstAudio = mutableListOf<Long>()
            val ttsStop = mutableListOf<Long>()
            val ttsScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val androidVoice = AndroidVoice(context, ttsScope)
            try {
                repeat(5) {
                    val started = CompletableDeferred<Long>()
                    val t0 = System.nanoTime()
                    val ch = Channel<String>(Channel.UNLIMITED).apply {
                        trySend("Baseline audio check for local voice timing.")
                    }
                    val job = launch {
                        runCatching {
                            androidVoice.speak(ch, VoiceRequest(communication = true)) { playing ->
                                if (playing && !started.isCompleted) started.complete((System.nanoTime() - t0) / 1_000_000L)
                            }
                        }
                    }
                    val firstMs = withTimeout(10_000) { started.await() }
                    ttsFirstAudio += firstMs
                    val s0 = System.nanoTime()
                    ch.close()
                    job.cancel()
                    job.join()
                    ttsStop += (System.nanoTime() - s0) / 1_000_000L
                }
            } catch (err: Exception) {
                Log.w(TAG, "TTS benchmark incomplete: ${err.javaClass.simpleName}: ${err.message}")
            } finally {
                ttsScope.cancel()
            }

            val pssAfterMb = (Debug.getPss() / 1024L).toInt()
            val runtime = Runtime.getRuntime()
            val heapUsedMb = ((runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L)).toInt()

            fun fmt(label: String, vals: List<Long>): String {
                val p = VoiceMetrics.percentile(vals) ?: return "$label=n/a"
                return "$label(n=${p.count}):p50=${p.p50}ms,p90=${p.p90}ms,p95=${p.p95}ms"
            }

            Log.i(
                TAG,
                "BASELINE_METRICS " + listOf(
                    fmt("playerWrite", writeLatencies),
                    fmt("playerFlush", flushLatencies),
                    fmt("micFrameInterval", jitterMs),
                    "micAecActive=$micAecActive",
                    fmt("androidTtsFirstAudio", ttsFirstAudio),
                    fmt("androidTtsStop", ttsStop),
                    "route=$route",
                    "pssBeforeMb=$pssBeforeMb",
                    "pssAfterMb=$pssAfterMb",
                    "heapUsedMb=$heapUsedMb",
                ).joinToString(" | "),
            )

            assertTrue("VoicePlayer write latency samples required", writeLatencies.size == 10)
            assertTrue("VoicePlayer flush latency samples required", flushLatencies.size == 10)
        } finally {
            router.close()
        }
    }

    private companion object {
        const val TAG = "LocalVoiceBaseline"
    }
}
