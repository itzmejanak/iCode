package dev.icode.mobile.data.voice.local

import androidx.annotation.Keep
import dev.icode.mobile.domain.voice.TinyAsrModels
import java.io.File
import org.json.JSONArray

/** JNI bridge to TinyASR (`app/src/main/cpp/icode_asr.c`). A handle is used by one thread at a time. */
@Keep
internal object TinyAsrNative {
    init {
        System.loadLibrary("icodeasr")
    }

    @JvmStatic external fun load(model: String, vad: ByteArray, threads: Int): Long

    @JvmStatic external fun languages(handle: Long): Array<String>

    /** TinyASR's words as its JSON arrays, one a line, in UTF-8. */
    @JvmStatic external fun transcribe(handle: Long, samples: FloatArray, language: String): ByteArray

    @JvmStatic external fun free(handle: Long)
}

/** One of TinyASR's language packs, loaded: about 60 MB, on its own two threads. */
internal class TinyAsr(model: File, vad: ByteArray, language: String) : LoadedRecognizer {
    private val handle = TinyAsrNative.load(model.path, vad, THREADS)
    private val code = TinyAsrModels.codeOf(language, TinyAsrNative.languages(handle).toList()) ?: language

    override fun transcribe(samples: FloatArray): String = wordsOf(TinyAsrNative.transcribe(handle, samples, code).decodeToString())

    override fun release() = TinyAsrNative.free(handle)

    companion object {
        /** On the owner's phone two threads are 13 times as fast as speech on its big cores, 6.6 times on its small ones. */
        private const val THREADS = 2

        /** The words of [lines] as they are written: `join` marks one that follows without a space. */
        fun wordsOf(lines: String): String = buildString {
            lines.lineSequence().filter { it.isNotBlank() }.forEach { line ->
                val words = JSONArray(line)
                for (index in 0 until words.length()) {
                    val word = words.getJSONObject(index)
                    if (isNotEmpty() && !word.optBoolean("join")) append(' ')
                    append(word.getString("text"))
                }
            }
        }
    }
}
