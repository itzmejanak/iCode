package dev.icode.mobile.data.voice.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import dev.icode.mobile.domain.voice.PcmRingBuffer
import dev.icode.mobile.domain.voice.SpeechFailure
import kotlinx.coroutines.delay

/** Where a cloud voice's audio plays: 16-bit mono PCM, in the order it is given (docs/voice-and-phone-control.md). */
internal interface VoiceOutput {
    /** Plays [pcm] — whole samples ([WholeSamples]) — at [rate] after what came before; returns once it is queued. */
    suspend fun play(pcm: ByteArray, rate: Int)

    /** Returns once everything queued has been heard. */
    suspend fun drain()

    /** Discards queued audio immediately without closing the output, ready for the next response (#67). */
    fun flush() {}

    /** Sets playback gain (`0f..1f`) for smooth ducking and fade-out (#80). */
    fun setVolume(gain: Float) {}

    /** Linear RMS amplitude (`0f..1f`) of the latest played chunk for unclamped echo gating (#80). */
    val currentRms: Float get() = 0f

    /** Silence at once, and what is queued goes; the output is not used again. */
    fun close()
}

/**
 * Android's `AudioTrack`, streaming and kept warm across sentences when sample rate matches,
 * with `USAGE_VOICE_COMMUNICATION` in live sessions so hardware AEC cancels TTS echo (#80).
 * Writes never block, so a session that is hushed stops at once.
 */
internal class VoicePlayer(
    private val communication: Boolean = false,
    private val onLevel: (Float) -> Unit = {},
) : VoiceOutput {
    private val trackLock = Any()
    private var track: AudioTrack? = null
    private var rate = 0
    private var closed = false
    private var volumeGain = 1f
    @Volatile override var currentRms: Float = 0f
        private set

    /** Frames written since the track last started or flushed. */
    private var written = 0L

    override fun setVolume(gain: Float) {
        val clamped = gain.coerceIn(0f, 1f)
        synchronized(trackLock) {
            volumeGain = clamped
            track?.takeIf { !closed }?.let { runCatching { it.setVolume(clamped) } }
        }
    }

    override fun flush() {
        synchronized(trackLock) {
            val current = track ?: return
            if (closed) return
            // Mute before pause/flush to prevent audible click/pop on barge-in (#80).
            runCatching { current.setVolume(0f) }
            runCatching { current.pause() }
            runCatching { current.flush() }
            written = 0L
        }
        currentRms = 0f
        onLevel(0f)
    }

    override suspend fun play(pcm: ByteArray, rate: Int) {
        if (pcm.isEmpty()) return
        val current = trackAt(rate)
        var offset = 0
        synchronized(trackLock) {
            if (closed || track !== current) return
            runCatching { current.setVolume(volumeGain) }
            if (current.playState != AudioTrack.PLAYSTATE_PLAYING) current.play()
        }
        val rms = PcmRingBuffer.rms(PcmRingBuffer.pcm16ToFloat(pcm))
        currentRms = rms
        onLevel(PcmRingBuffer.perceptualLevel(rms))
        while (offset < pcm.size) {
            val wrote = synchronized(trackLock) {
                if (closed || track !== current) return
                current.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_NON_BLOCKING)
            }
            if (wrote < 0) throw ProviderFailed(SpeechFailure.Failed, "The phone could not play the voice")
            offset += wrote
            if (wrote == 0) delay(WAIT_MILLIS)
        }
        synchronized(trackLock) {
            if (!closed && track === current) written += pcm.size / 2
        }
    }

    /**
     * Waits for queued frames to play out while keeping the initialized [AudioTrack] warm for the
     * next sentence at the same sample rate (zero reopen gap, #80).
     */
    override suspend fun drain() {
        val (target, waitMillis) = synchronized(trackLock) {
            val current = track ?: return
            if (closed || written == 0L || rate <= 0) return
            val played = current.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            val left = (written - played).coerceAtLeast(0L)
            current to (left * 1_000L / rate + TAIL_MILLIS)
        }
        if (waitMillis > 0L) delay(waitMillis)
        synchronized(trackLock) {
            if (!closed && track === target) {
                runCatching { target.pause() }
                runCatching { target.flush() }
                written = 0L
            }
        }
        currentRms = 0f
        onLevel(0f)
    }

    override fun close() {
        synchronized(trackLock) {
            closed = true
            releaseTrackLocked()
        }
        currentRms = 0f
        onLevel(0f)
    }

    private fun releaseTrackLocked() {
        track?.run {
            runCatching { setVolume(0f) }
            runCatching { pause() }
            runCatching { flush() }
            runCatching { release() }
        }
        track = null
        written = 0L
    }

    private suspend fun trackAt(rate: Int): AudioTrack {
        synchronized(trackLock) {
            if (closed) throw ProviderFailed(SpeechFailure.Unavailable)
            track?.takeIf { this.rate == rate }?.let { return it }
        }
        drain()
        synchronized(trackLock) {
            if (closed) throw ProviderFailed(SpeechFailure.Unavailable)
            releaseTrackLocked()
            val bytes = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (bytes <= 0) throw ProviderFailed(SpeechFailure.Unavailable)
            val created = AudioTrack.Builder()
                .setAudioAttributes(if (communication) COMMUNICATION else SPEECH)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(bytes * 2, rate * 2 / 5))
                .build()
            if (created.state != AudioTrack.STATE_INITIALIZED) {
                runCatching { created.release() }
                throw ProviderFailed(SpeechFailure.Unavailable)
            }
            runCatching { created.setVolume(volumeGain) }
            this.rate = rate
            track = created
            return created
        }
    }

    companion object {
        /** The assistant speaking: the attributes Android's own voice speaks with here. */
        val SPEECH: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        /** Full-duplex live voice output paired with Android hardware AEC (#67, #80). */
        val COMMUNICATION: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        private const val WAIT_MILLIS = 10L

        /** What the output path holds after the track's last frame. */
        private const val TAIL_MILLIS = 60L
    }
}

/**
 * While anything is read aloud, requests audio focus (ducking other sound for one-shot speech,
 * exclusive transient focus for live communication sessions) and notifies [onFocusLost] on calls,
 * alarms, or competing audio (#80).
 */
internal class VoiceFocus(
    context: Context,
    communication: Boolean = false,
    private val onFocusLost: (transient: Boolean, mayDuck: Boolean) -> Unit = { _, _ -> },
) {
    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)
    private var held = false

    private val listener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                synchronized(this) { held = false }
                onFocusLost(false, false)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> onFocusLost(true, false)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> onFocusLost(true, true)
        }
    }

    private val request = AudioFocusRequest.Builder(
        if (communication) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
    )
        .setAudioAttributes(if (communication) VoicePlayer.COMMUNICATION else VoicePlayer.SPEECH)
        .setOnAudioFocusChangeListener(listener)
        .build()

    @Synchronized
    fun hold(speaking: Boolean) {
        if (speaking == held) return
        held = speaking
        if (speaking) audio.requestAudioFocus(request) else audio.abandonAudioFocusRequest(request)
    }
}
