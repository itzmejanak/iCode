package dev.icode.mobile.domain.voice

/** Output action produced by [DualStageBargeIn] on each 32 ms audio frame during playback. */
enum class BargeInAction {
    None,
    Duck,
    Interrupt,
    RestoreVolume,
}

/**
 * Dual-stage echo-gated barge-in state machine (#80):
 * - Stage 1 (~96 ms of speech above echo gate): returns [BargeInAction.Duck] so playback softens
 *   while audio accumulates in the pre-roll ring buffer.
 * - Stage 2 (~192 ms sustained speech): returns [BargeInAction.Interrupt] to flush playback and
 *   hand the utterance (including pre-roll) to STT.
 * - False trigger (cough, click, echo burst < 192 ms): returns [BargeInAction.RestoreVolume] once
 *   quiet returns, continuing the assistant's sentence smoothly.
 */
class DualStageBargeIn(
    private val duckFrames: Int = 3,
    private val interruptFrames: Int = 6,
    private val restoreQuietFrames: Int = 4,
    private val vadThresholdAec: Float = 0.55f,
    private val vadThresholdNoAec: Float = 0.78f,
    private val noAecPlaybackRatio: Float = 1.45f,
    private val minSpeechRms: Float = 0.025f,
) {
    init {
        require(duckFrames >= 1) { "duckFrames must be >= 1" }
        require(interruptFrames > duckFrames) { "interruptFrames must exceed duckFrames" }
        require(restoreQuietFrames >= 1) { "restoreQuietFrames must be >= 1" }
    }

    private var state = State.Idle
    private var speechStreak = 0
    private var quietStreak = 0

    val ducked: Boolean get() = state == State.Ducked

    fun reset() {
        state = State.Idle
        speechStreak = 0
        quietStreak = 0
    }

    fun observe(vadProb: Float, micRms: Float, playbackRms: Float, aecActive: Boolean): BargeInAction {
        val isSpeech = passesEchoGate(vadProb, micRms, playbackRms, aecActive)
        return when (state) {
            State.Idle -> {
                if (isSpeech) {
                    speechStreak++
                    quietStreak = 0
                    if (speechStreak >= duckFrames) {
                        state = State.Ducked
                        BargeInAction.Duck
                    } else {
                        BargeInAction.None
                    }
                } else {
                    speechStreak = (speechStreak - 1).coerceAtLeast(0)
                    BargeInAction.None
                }
            }
            State.Ducked -> {
                if (isSpeech) {
                    quietStreak = 0
                    speechStreak++
                    if (speechStreak >= interruptFrames) {
                        reset()
                        BargeInAction.Interrupt
                    } else {
                        BargeInAction.None
                    }
                } else {
                    quietStreak++
                    if (quietStreak >= restoreQuietFrames) {
                        reset()
                        BargeInAction.RestoreVolume
                    } else {
                        BargeInAction.None
                    }
                }
            }
        }
    }

    private fun passesEchoGate(vadProb: Float, micRms: Float, playbackRms: Float, aecActive: Boolean): Boolean =
        if (!aecActive && playbackRms > NO_AEC_PLAYBACK_ACTIVE_RMS) {
            vadProb >= vadThresholdNoAec && micRms >= maxOf(minSpeechRms, playbackRms * noAecPlaybackRatio)
        } else {
            vadProb >= vadThresholdAec && micRms >= minSpeechRms
        }

    private enum class State { Idle, Ducked }

    companion object {
        const val DUCK_VOLUME = 0.20f
        const val FULL_VOLUME = 1.0f
        private const val NO_AEC_PLAYBACK_ACTIVE_RMS = 0.06f
    }
}
