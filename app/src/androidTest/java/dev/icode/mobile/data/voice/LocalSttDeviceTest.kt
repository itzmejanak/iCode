package dev.icode.mobile.data.voice

import android.content.Intent
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.k2fsa.sherpa.onnx.WaveReader
import dev.icode.mobile.MainActivity
import dev.icode.mobile.data.voice.local.LocalAsrBackend
import dev.icode.mobile.data.voice.local.LocalModelDownloader
import dev.icode.mobile.data.voice.local.LocalModelStore
import dev.icode.mobile.data.voice.local.LocalSpeechRuntime
import dev.icode.mobile.data.voice.local.SileroVadDetector
import dev.icode.mobile.data.voice.local.SmartTurnEngine
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.VoiceMetrics
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Local voice verification on physical Android hardware (#80):
 * Installs the automatic Droid English recognizer plus VAD/turn models, then measures inference
 * latency, real-time factor, transcript coverage, and process memory.
 */
@RunWith(AndroidJUnit4::class)
class LocalSttDeviceTest {

    @Test
    fun localVadSmartTurnAndDroidParakeetRunOfflineOnDevice(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
        val downloader = LocalModelDownloader()
        val store = LocalModelStore(
            rootDir = File(context.applicationContext.filesDir, LocalModelStore.DIR_NAME),
            prefs = context.applicationContext.getSharedPreferences(LocalModelStore.PREFS_NAME, 0),
            downloader = downloader,
        )
        val runtime = LocalSpeechRuntime(store)
        try {
            val vadSpec = LocalModelCatalog.byId(LocalModelCatalog.VAD_SILERO_ID)!!
            val turnSpec = LocalModelCatalog.byId(LocalModelCatalog.SMART_TURN_ID)!!
            val sttSpec = LocalModelCatalog.recommendedSttFor("en-US")
            for (spec in listOf(vadSpec, turnSpec, sttSpec)) {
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
            }

            // 1. Silero VAD v6.2 latency & separation on silence.
            val vadFile = store.fileOf(vadSpec, vadSpec.requiredFiles.single())
            val vadTimesMs = mutableListOf<Long>()
            val vad = SileroVadDetector.open(vadFile, isV5OrNewer = true)
            var silenceProb = 0f
            vad.use { detector ->
                val silence = FloatArray(SileroVadDetector.VAD_WINDOW)
                repeat(10) {
                    val t0 = System.nanoTime()
                    silenceProb = detector.speechProbability(silence)
                    vadTimesMs += (System.nanoTime() - t0) / 1_000_000L
                }
            }
            assertTrue("Silence probability should stay low (got $silenceProb)", silenceProb < 0.5f)
            val vadStats = VoiceMetrics.percentile(vadTimesMs)!!

            // 2. Smart Turn v3.2 native libicodeturn latency (5 runs).
            val turnFile = store.fileOf(turnSpec, turnSpec.requiredFiles.single())
            val turnTimesMs = mutableListOf<Long>()
            var turnProb = -1f
            SmartTurnEngine(turnFile, threads = 2).use { engine ->
                val clip = FloatArray(16_000 * 2)
                repeat(5) {
                    val t0 = System.nanoTime()
                    turnProb = engine.completeProbability(clip)
                    turnTimesMs += (System.nanoTime() - t0) / 1_000_000L
                }
            }
            val turnStats = VoiceMetrics.percentile(turnTimesMs)!!

            // 3. Droid's locale-selected Parakeet Unified EN load + greedy offline decode.
            val wavFile = File(context.cacheDir, "parakeet_test_0.wav")
            if (!wavFile.isFile) {
                downloader.download(TEST_WAV_URL, wavFile, expectedSha256 = null, name = "test wav") { _, _ -> }
            }
            val wave = WaveReader.readWave(wavFile.path)
            assertEquals("Droid STT accepts 16 kHz speech", 16_000, wave.sampleRate)
            val audioSeconds = wave.samples.size.toFloat() / wave.sampleRate

            val loadStart = System.nanoTime()
            runtime.warmUp(sttSpec, "en-US")
            val loadMs = (System.nanoTime() - loadStart) / 1_000_000L

            val backend = runtime.backendFor(sttSpec) as LocalAsrBackend.Offline
            val decodeTimesMs = mutableListOf<Long>()
            var recognized = ""
            repeat(5) {
                val decodeStart = System.nanoTime()
                recognized = backend.transcribe(wave.samples, "en-US")
                decodeTimesMs += (System.nanoTime() - decodeStart) / 1_000_000L
            }
            val decodeStats = VoiceMetrics.percentile(decodeTimesMs)!!
            val rtf = if (audioSeconds > 0f) (decodeStats.p50 / 1000f) / audioSeconds else 0f
            val pssMb = (Debug.getPss() / 1024L).toInt()

            Log.i(
                TAG,
                "LOCAL_STT vad(p50=${vadStats.p50}ms,p95=${vadStats.p95}ms,silenceP=%.3f) | ".format(silenceProb) +
                    "turn(p50=${turnStats.p50}ms,p95=${turnStats.p95}ms,prob=%.3f) | ".format(turnProb) +
                    "parakeet-en(load=${loadMs}ms,decode(p50=${decodeStats.p50}ms,p90=${decodeStats.p90}ms,p95=${decodeStats.p95}ms),audio=%.2fs,rtf(p50)=%.3f) | ".format(audioSeconds, rtf) +
                    "diskMb=${store.diskUsedMb()} pssMb=$pssMb text=\"$recognized\"",
            )
            val normalized = recognized.lowercase()
            assertTrue("Parakeet must recognize the sample's opening words (got: '$recognized')", "early nightfall" in normalized)
            assertTrue("Parakeet must recognize the sample's middle words (got: '$recognized')", "yellow lamps" in normalized)
            assertTrue("Parakeet should decode faster than the speech duration (RTF=$rtf)", rtf < 1f)
        } finally {
            runtime.release(wait = true)
        }
    }

    private companion object {
        const val TAG = "LocalSttDeviceTest"
        const val TEST_WAV_URL =
            "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-en-2023-06-26/resolve/672fbf1b30579d6585301139bb363f42a0ad4a24/test_wavs/0.wav"
    }
}
