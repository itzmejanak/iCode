package dev.icode.mobile.domain.voice

/** What [DualStageBargeIn] asks for on a 32 ms audio frame. */
enum class BargeInAction {
    None,

    /** Speak more softly: someone may be starting to talk. */
    Duck,

    /** Someone is talking: find out what they say ([SpokenOver]). */
    Listen,

    /** It was nothing. */
    RestoreVolume,
}

/**
 * Tells someone talking from other sounds while the assistant speaks or works (#80), past its own echo:
 * about 100 ms of voice softens the assistant, about 320 ms asks for the words. A cough, a click or a
 * door ends before that, and the sentence goes on as it was. It never decides more than to listen.
 */
class DualStageBargeIn(
    private val duckFrames: Int = 3,
    private val listenFrames: Int = 10,
    private val restoreQuietFrames: Int = 4,
    private val vadThresholdAec: Float = 0.55f,
    private val vadThresholdNoAec: Float = 0.78f,
    private val noAecPlaybackRatio: Float = 1.45f,
    private val minSpeechRms: Float = 0.025f,
) {
    init {
        require(duckFrames >= 1) { "duckFrames must be >= 1" }
        require(listenFrames > duckFrames) { "listenFrames must exceed duckFrames" }
        require(restoreQuietFrames >= 1) { "restoreQuietFrames must be >= 1" }
    }

    private var state = State.Idle
    private var speechStreak = 0
    private var quietStreak = 0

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
                    if (speechStreak >= listenFrames) {
                        reset()
                        BargeInAction.Listen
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
