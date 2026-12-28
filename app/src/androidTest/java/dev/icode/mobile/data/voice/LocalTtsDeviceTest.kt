package dev.icode.mobile.data.voice

import android.content.Intent
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.icode.mobile.MainActivity
import dev.icode.mobile.data.voice.local.LocalModelDownloader
import dev.icode.mobile.data.voice.local.LocalModelStore
import dev.icode.mobile.data.voice.local.LocalTtsRuntime
import dev.icode.mobile.data.voice.local.LocalVoiceEngine
import dev.icode.mobile.data.voice.speech.VoiceOutput
import dev.icode.mobile.data.voice.speech.VoicePlayer
import dev.icode.mobile.data.voice.speech.VoiceRequest
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.PcmRingBuffer
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Phase 3 real-device verification on physical Android 14 hardware (#80):
 * Installs SHA-256-verified Piper LJSpeech EN INT8 and Kokoro-82M EN INT8 (with shared lexicon),
 * then measures cold load, TTFA, RTF, inter-sentence gap, RMS, barge-in stop, disk MB, and PSS.
 */
@RunWith(AndroidJUnit4::class)
class LocalTtsDeviceTest {

    @Test
    fun piperAndKokoroSynthesizeAndStreamOfflineOnDevice(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
        val store = LocalModelStore(
            rootDir = File(context.applicationContext.filesDir, LocalModelStore.DIR_NAME),
            prefs = context.applicationContext.getSharedPreferences(LocalModelStore.PREFS_NAME, 0),
            downloader = LocalModelDownloader(),
        )
        val runtime = LocalTtsRuntime(store)
        try {
            val targets = listOf(
                LocalModelCatalog.byId(LocalModelCatalog.PIPER_COMPACT_TTS)!!,
                LocalModelCatalog.byId(LocalModelCatalog.DEFAULT_TTS)!!,
            )
            for (spec in targets) {
                if (!store.isInstalled(spec)) {
                    Log.i(TAG, "Downloading ${spec.id} (${spec.sizeMb} MB)…")
                    var lastBucket = -1
                    store.install(spec) { p, status ->
                        val pct = p?.let { (it * 100f).toInt() } ?: return@install
                        val bucket = pct / 10
                        if (bucket > lastBucket) {
                            lastBucket = bucket
                            Log.i(TAG, "$status $pct%")
                        }
                    }
                }
                assertTrue("${spec.id} must be installed", store.isInstalled(spec))

                val loadStart = System.nanoTime()
                val backend = runtime.backendFor(spec)
                val loadMs = (System.nanoTime() - loadStart) / 1_000_000L

                val player = VoicePlayer(communication = true)
                val probe = MeasuringOutput(player)
                val engine = LocalVoiceEngine(store, runtime, output = { probe })
                val sentences = Channel<String>(capacity = 4).apply {
                    trySend("Version v1.2.0 is ready in 50 ms.")
                    trySend("Everything works completely offline on this phone.")
                    close()
                }
                val startNs = System.nanoTime()
                probe.startNs = startNs
                engine.speak(sentences, VoiceRequest(model = spec.id)) {}
                val totalMs = (System.nanoTime() - startNs) / 1_000_000L
                val audioSec = probe.totalSamples.toFloat() / backend.sampleRate.coerceAtLeast(1)
                val rtf = if (audioSec > 0f) (totalMs / 1000f) / audioSec else 0f

                // Measure barge-in cancel-to-stop latency on a longer sentence.
                val stopPlayer = VoicePlayer(communication = true)
                val firstChunk = CompletableDeferred<Unit>()
                val stopProbe = MeasuringOutput(stopPlayer, onFirstChunk = { firstChunk.complete(Unit) })
                val stopEngine = LocalVoiceEngine(store, runtime, output = { stopProbe })
                val stopSentences = Channel<String>(capacity = 2).apply {
                    trySend("This is a longer sentence to verify instant local barge-in cancellation on real hardware.")
                    close()
                }
                val speakJob = launch { stopEngine.speak(stopSentences, VoiceRequest(model = spec.id)) {} }
                firstChunk.await()
                val cancelStartNs = System.nanoTime()
                speakJob.cancel()
                speakJob.join()
                val cancelMs = (System.nanoTime() - cancelStartNs) / 1_000_000L

                val pssMb = (Debug.getPss() / 1024L).toInt()
                Log.i(
                    TAG,
                    "LOCAL_TTS model=${spec.id} sr=${backend.sampleRate} spk=${backend.numSpeakers} " +
                        "load=${loadMs}ms ttfa=${probe.ttfaMs}ms total=${totalMs}ms audio=%.2fs rtf=%.3f ".format(audioSec, rtf) +
                        "chunks=${probe.chunks} maxGap=${probe.maxGapMs}ms drains=${probe.drains} " +
                        "rms=%.4f cancel=${cancelMs}ms diskMb=${store.diskUsedMb()} pssMb=$pssMb".format(probe.peakRms),
                )
                assertTrue("${spec.id} produced no audio", probe.totalSamples > 0)
                assertTrue("${spec.id} output was near-silent (${probe.peakRms})", probe.peakRms > 0.005f)
                runtime.releaseModel(spec.id)
            }
        } finally {
            runtime.release(wait = true)
        }
    }

    private class MeasuringOutput(
        private val delegate: VoiceOutput,
        private val onFirstChunk: (() -> Unit)? = null,
    ) : VoiceOutput {
        var startNs = System.nanoTime()
        var ttfaMs = -1L
        var chunks = 0
        var totalSamples = 0L
        var drains = 0
        var maxGapMs = 0L
        var peakRms = 0f
        private var lastPlayEndNs = 0L

        override suspend fun play(pcm: ByteArray, rate: Int) {
            val now = System.nanoTime()
            if (ttfaMs < 0L) {
                ttfaMs = (now - startNs) / 1_000_000L
                onFirstChunk?.invoke()
            } else if (lastPlayEndNs > 0L) {
                maxGapMs = maxOf(maxGapMs, (now - lastPlayEndNs) / 1_000_000L)
            }
            chunks++
            totalSamples += pcm.size / 2
            val rms = PcmRingBuffer.rms(PcmRingBuffer.pcm16ToFloat(pcm))
            if (rms > peakRms) peakRms = rms
            delegate.play(pcm, rate)
            lastPlayEndNs = System.nanoTime()
        }

        override suspend fun drain() {
            drains++
            delegate.drain()
        }

        override fun setVolume(gain: Float) = delegate.setVolume(gain)
        override fun flush() = delegate.flush()
        override fun close() = delegate.close()
    }

    private companion object {
        const val TAG = "LocalTtsDeviceTest"
    }
}
