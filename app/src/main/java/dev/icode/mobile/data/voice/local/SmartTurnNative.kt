package dev.icode.mobile.data.voice.local

import dev.icode.mobile.domain.voice.WhisperMelFeatures
import java.io.File

/**
 * JNI bridge to `libicodeturn.so` (`app/src/main/cpp/icode_turn.c`), running Pipecat Smart Turn v3.2
 * directly on `sherpa-onnx`'s bundled `libonnxruntime.so` (#80).
 */
internal object SmartTurnNative {
    @Volatile private var loaded = false

    fun ensureLoaded(): Boolean {
        if (loaded) return true
        return synchronized(this) {
            if (loaded) return@synchronized true
            val ok = runCatching {
                System.loadLibrary("onnxruntime")
                System.loadLibrary("icodeturn")
                true
            }.getOrDefault(false)
            loaded = ok
            ok
        }
    }

    @JvmStatic external fun open(path: String, threads: Int): Long

    @JvmStatic external fun run(handle: Long, features: FloatArray): Float

    @JvmStatic external fun close(handle: Long)
}

/** Owns one loaded Smart Turn v3.2 ONNX session with synchronized inference and idempotent close (#80). */
internal class SmartTurnEngine(model: File, threads: Int = 2) : AutoCloseable {
    private val lock = Any()
    private val handle: Long
    private var closed = false

    init {
        check(SmartTurnNative.ensureLoaded()) { "Native Smart Turn library unavailable" }
        handle = SmartTurnNative.open(model.path, threads)
        check(handle != 0L) { "Unable to open Smart Turn model: ${model.name}" }
    }

    /** Probability (`0f..1f`) that [audio] (16 kHz mono float) ends a complete spoken turn, or -1f if closed. */
    fun completeProbability(audio: FloatArray): Float {
        val features = WhisperMelFeatures.extract(audio)
        return synchronized(lock) {
            if (closed) -1f else SmartTurnNative.run(handle, features)
        }
    }

    override fun close() = synchronized(lock) {
        if (closed) return@synchronized
        closed = true
        SmartTurnNative.close(handle)
    }
}
