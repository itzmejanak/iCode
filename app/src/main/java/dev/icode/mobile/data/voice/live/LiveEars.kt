package dev.icode.mobile.data.voice.live

import dev.icode.mobile.domain.voice.BargeInAction
import dev.icode.mobile.domain.voice.DualStageBargeIn
import dev.icode.mobile.domain.voice.UserVoice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** iCode's own microphone during a live conversation (#67, #80), beside whoever recognizes the words. Closed while [muted]. */
internal class LiveEars(
    private val microphone: () -> Flow<LiveAudioFrame>,
    private val muted: StateFlow<Boolean>,
    private val speech: LiveSpeech,
) {
    /** Keeps it open while [shared] with the recognizer: from one hearing to the next, no word is lost. Tells [onVoice] when the user speaks. */
    suspend fun stayOpen(shared: Flow<Boolean>, onVoice: (Boolean) -> Unit) =
        combine(shared, muted) { on, off -> on && !off }.distinctUntilChanged().collectLatest { open ->
            if (!open) return@collectLatest
            val user = UserVoice()
            try {
                // One that fails says so to the hearing.
                microphone().catch { }.collect { if (user.hears(it.vadProb)) onVoice(user.speaks) }
            } finally {
                if (user.speaks) onVoice(false)
            }
        }

    /** Tells [onVoice] of someone talking over the assistant, unless their words are [heard] already. */
    suspend fun watch(heard: () -> Boolean, onAec: (Boolean) -> Unit, onVoice: () -> Unit): Nothing = muted.collectLatest { off ->
        if (off) return@collectLatest
        val bargeIn = DualStageBargeIn()
        microphone().catch { onAec(false) }.collect { frame ->
            onAec(frame.aecActive)
            if (heard()) return@collect bargeIn.reset()
            when (bargeIn.observe(frame.vadProb, frame.rms, speech.rms, frame.aecActive)) {
                BargeInAction.Duck -> speech.setVolume(DualStageBargeIn.DUCK_VOLUME)
                BargeInAction.RestoreVolume -> speech.setVolume(DualStageBargeIn.FULL_VOLUME)
                BargeInAction.Listen -> onVoice()
                BargeInAction.None -> Unit
            }
        }
    }
}
