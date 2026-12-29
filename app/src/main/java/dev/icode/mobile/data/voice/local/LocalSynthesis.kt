package dev.icode.mobile.data.voice.local

import dev.icode.mobile.data.voice.speech.ProviderFailed
import dev.icode.mobile.data.voice.speech.Synthesis
import dev.icode.mobile.data.voice.speech.VoiceRequest
import dev.icode.mobile.domain.voice.LocalModelCatalog
import dev.icode.mobile.domain.voice.LocalModelSpec
import dev.icode.mobile.domain.voice.PcmAudio
import dev.icode.mobile.domain.voice.SpeechFailure
import dev.icode.mobile.domain.voice.SpokenText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The voice on this phone (#80), one sentence at a time like every other provider's. */
internal class LocalSynthesis(
    private val store: LocalModelStore,
    private val scope: CoroutineScope,
    private val backendFor: (LocalModelSpec) -> LocalTtsBackend,
) : Synthesis {
    override suspend fun prepare(request: VoiceRequest) {
        voice(request)
    }

    override suspend fun say(text: String, previous: String?, request: VoiceRequest, audio: suspend (pcm: ByteArray, rate: Int) -> Unit) {
        val words = SpokenText.normalizeForSpeech(text).trim().ifEmpty { return }
        val (spec, backend) = voice(request)
        val speaker = spec.speakers.indexOf(request.voice).coerceIn(0, backend.numSpeakers - 1)
        val chunks = Channel<ByteArray>(CHUNKS)
        // Not this coroutine's child: native code stops only between chunks, and silence does not wait for it.
        scope.launch(Dispatchers.Default) {
            val failed = runCatching {
                backend.synthesize(words, speaker, request.speed ?: 1f) { chunks.trySendBlocking(PcmAudio.toPcm16(it)).isSuccess }
            }.exceptionOrNull()
            chunks.close(failed)
        }
        try {
            for (pcm in chunks) audio(pcm, backend.sampleRate)
        } finally {
            chunks.cancel()
        }
    }

    private suspend fun voice(request: VoiceRequest): Pair<LocalModelSpec, LocalTtsBackend> {
        val spec = LocalModelCatalog.voiceFor(request.model, store::isInstalled).takeIf(store::isInstalled)
            ?: throw ProviderFailed(SpeechFailure.NoModel)
        return spec to withContext(Dispatchers.IO) { backendFor(spec) }
    }

    private companion object {
        const val CHUNKS = 16
    }
}
