package dev.icode.mobile.data.voice.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import dev.icode.mobile.domain.voice.PcmAudio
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

    /** Pauses the sound where it is, or goes on from there. */
    fun hold(on: Boolean) {}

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
    private var held = false
    private var flushes = 0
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
            runCatching { current.setVolume(volumeGain) }
            written = 0L
            flushes++
        }
        currentRms = 0f
        onLevel(0f)
    }

    override suspend fun play(pcm: ByteArray, rate: Int) {
        if (pcm.isEmpty()) return
        val current = trackAt(rate)
        val began = synchronized(trackLock) { flushes }
        val rms = PcmAudio.rms(PcmAudio.toFloat(pcm))
        currentRms = rms
        onLevel(PcmAudio.level(rms))
        var offset = 0
        while (offset < pcm.size) {
            val wrote = synchronized(trackLock) {
                // Flushed meanwhile, the rest of it goes too.
                if (closed || track !== current || flushes != began) return
                if (!held && current.playState != AudioTrack.PLAYSTATE_PLAYING) current.play()
                current.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_NON_BLOCKING).also { if (it > 0) written += it / 2 }
            }
            if (wrote < 0) throw ProviderFailed(SpeechFailure.Failed, "The phone could not play the voice")
            offset += wrote
            // Full, or held: nothing more fits until some of it is heard.
            if (wrote == 0) delay(WAIT_MILLIS)
        }
    }

    override fun hold(on: Boolean) {
        synchronized(trackLock) {
            held = on
            val current = track?.takeIf { !closed } ?: return
            runCatching { if (on) current.pause() else if (written > 0L) current.play() }
        }
        if (on) onLevel(0f)
    }

    /**
     * Waits until everything written is heard, however long it is held, and keeps the track for the
     * next sentence. Cancelled meanwhile, it changes nothing: the sound goes on.
     */
    override suspend fun drain() {
        val target = synchronized(trackLock) { track } ?: return
        var last = -1L
        var still = 0
        var tail = TAIL_MILLIS
        while (true) {
            val left = synchronized(trackLock) {
                if (closed || track !== target) return
                val played = target.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                still = if (held || played != last) 0 else still + 1
                last = played
                written - played
            }
            if (left <= 0L) break
            if (still == STALLED) {
                // Less than the track starts with never sounds unless it is told that no more comes.
                runCatching { target.stop() }
                tail += left * 1_000L / rate
                break
            }
            delay(WAIT_MILLIS)
        }
        delay(tail)
        synchronized(trackLock) {
            if (closed || track !== target) return
            runCatching { target.pause() }
            runCatching { target.flush() }
            written = 0L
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
            // Sound starts once a fifth of a second is here, not once the whole buffer is full.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) runCatching { created.setStartThresholdInFrames(rate / 5) }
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

        /** Waits without a frame heard before the track counts as run dry: about 300 ms. */
        private const val STALLED = 30

        /** What the output path holds after the track's last frame. */
        private const val TAIL_MILLIS = 60L
    }
}

/**
 * Audio focus while the assistant speaks or a live conversation is open (docs/voice-and-phone-control.md).
 * Another app that needs the sound for a moment — a call, an alarm, a voice message — [pause]s the
 * speech, which goes on when it is given back; one that takes it for good is told by [lost]. A
 * notification's chime asks others only to be quieter, which Android does by itself.
 */
internal class VoiceFocus(
    context: Context,
    communication: Boolean = false,
    private val pause: (Boolean) -> Unit,
    private val lost: () -> Unit,
) {
    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)
    private var held = false

    private val listener = AudioManager.OnAudioFocusChangeListener { change ->
        // What comes after it was let go says nothing any more.
        val ours = synchronized(this) { held.also { if (change == AudioManager.AUDIOFOCUS_LOSS) held = false } }
        when (change.takeIf { ours }) {
            AudioManager.AUDIOFOCUS_GAIN -> pause(false)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pause(true)
            AudioManager.AUDIOFOCUS_LOSS -> lost()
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
