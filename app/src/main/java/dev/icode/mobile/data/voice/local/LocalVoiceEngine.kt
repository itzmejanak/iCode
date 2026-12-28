package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.voice.speech.ProviderFailed
import dev.icode.mobile.data.voice.speech.VoiceEngine
import dev.icode.mobile.data.voice.speech.VoiceOutput
import dev.icode.mobile.data.voice.speech.VoiceRequest
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.SpeechFailure
import dev.icode.mobile.domain.voice.SpokenText
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext

/**
 * Fully offline streaming [VoiceEngine] backed by `sherpa-onnx` [OfflineTts] (Kokoro-82M INT8 or
 * Piper VITS INT8, #80). Pipelines sentence N+1 while sentence N plays into the same warm
 * [VoiceOutput], bridging short synthesis handoffs without reopening the track and exposing longer
 * pauses honestly, aborting native synthesis immediately on barge-in.
 */
internal class LocalVoiceEngine(
    private val store: LocalModelStore,
    private val runtime: LocalTtsRuntime,
    private val output: () -> VoiceOutput,
    private val backendFactory: (LocalModelSpec) -> LocalTtsBackend = runtime::backendFor,
) : VoiceEngine {

    override suspend fun speak(sentences: ReceiveChannel<String>, request: VoiceRequest, playing: (Boolean) -> Unit) = coroutineScope {
        val spec = resolveModel(request.model)
            ?: throw ProviderFailed(SpeechFailure.Unavailable, "Download an on-device voice in Settings › Assistant › Voice")
        val backend = try {
            withContext(Dispatchers.IO) { backendFactory(spec) }
        } catch (stopped: CancellationException) {
            throw stopped
        } catch (err: Exception) {
            throw ProviderFailed(SpeechFailure.Failed, err.message ?: "Could not load ${spec.name}")
        }
        val speakerId = resolveSpeakerId(request.voice, spec.speakers, backend.numSpeakers)
        val speed = (request.speed ?: 1f).coerceIn(0.5f, 2.0f)
        val sampleRate = backend.sampleRate
        val cancelled = AtomicBoolean(false)
        val queue = Channel<Channel<ByteArray>>(capacity = 1)

        val producer = launch(Dispatchers.Default) {
            val producerContext = currentCoroutineContext()
            try {
                for (sentence in sentences) {
                    for (part in SpokenText.parts(sentence, MAX_PART_CHARS)) {
                        val normalized = SpokenText.normalizeForSpeech(part).trim()
                        if (normalized.isEmpty()) continue
                        val audio = Channel<ByteArray>(capacity = CHUNK_BUFFER_CAPACITY)
                        queue.send(audio)
                        try {
                            backend.synthesize(normalized, speakerId, speed) { samples ->
                                if (cancelled.get()) return@synthesize false
                                if (samples.isEmpty()) return@synthesize true
                                val pcm = floatToPcm16(samples)
                                try {
                                    runBlocking(producerContext) { audio.send(pcm) }
                                    !cancelled.get()
                                } catch (_: CancellationException) {
                                    cancelled.set(true)
                                    false
                                } catch (_: ClosedSendChannelException) {
                                    cancelled.set(true)
                                    false
                                }
                            }
                            audio.close()
                        } catch (stopped: CancellationException) {
                            cancelled.set(true)
                            audio.close(stopped)
                            throw stopped
                        } catch (failed: Exception) {
                            audio.close(failed)
                            return@launch
                        }
                    }
                }
            } finally {
                queue.close()
            }
        }

        val player = output()
        var sounding = false
        fun sound(now: Boolean) {
            if (sounding == now) return
            sounding = now
            playing(now)
        }
        try {
            while (true) {
                val result = if (sounding) {
                    withTimeoutOrNull(SYNTHESIS_HANDOFF_MS) { queue.receiveCatching() }
                } else {
                    queue.receiveCatching()
                }
                if (result == null) {
                    player.drain()
                    sound(false)
                    continue
                }
                val audio = result.getOrNull() ?: break
                while (true) {
                    val chunk = if (sounding) {
                        withTimeoutOrNull(SYNTHESIS_HANDOFF_MS) { audio.receiveCatching() }
                    } else {
                        audio.receiveCatching()
                    }
                    if (chunk == null) {
                        player.drain()
                        sound(false)
                        continue
                    }
                    chunk.exceptionOrNull()?.let { throw it }
                    val pcm = chunk.getOrNull() ?: break
                    sound(true)
                    player.play(pcm, sampleRate)
                }
            }
            if (sounding) player.drain()
            sound(false)
        } finally {
            cancelled.set(true)
            producer.cancel()
            player.close()
            sound(false)
        }
    }

    private fun resolveModel(requestedId: String?): LocalModelSpec? {
        requestedId?.let(LocalModelCatalog::byId)?.takeIf { it.ttsKind != null && store.isInstalled(it) }?.let { return it }
        LocalModelCatalog.byId(store.activeTtsId())?.takeIf { it.ttsKind != null && store.isInstalled(it) }?.let { return it }
        return LocalModelCatalog.ttsModels().firstOrNull(store::isInstalled)
    }

    companion object {
        private const val MAX_PART_CHARS = 400
        private const val CHUNK_BUFFER_CAPACITY = 16
        private const val SYNTHESIS_HANDOFF_MS = 120L

        fun resolveSpeakerId(voice: String?, speakers: List<String>, numSpeakers: Int): Int {
            if (numSpeakers <= 1 || voice.isNullOrBlank()) return 0
            voice.toIntOrNull()?.takeIf { it in 0 until numSpeakers }?.let { return it }
            return speakers.indexOfFirst { it.equals(voice, ignoreCase = true) }
                .takeIf { it in 0 until numSpeakers } ?: 0
        }

        fun floatToPcm16(samples: FloatArray): ByteArray {
            val pcm = ByteArray(samples.size * 2)
            for (i in samples.indices) {
                val value = (samples[i].coerceIn(-1f, 1f) * 32767f).toInt()
                pcm[i * 2] = (value and 0xFF).toByte()
                pcm[i * 2 + 1] = ((value ushr 8) and 0xFF).toByte()
            }
            return pcm
        }
    }
}
