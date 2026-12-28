package dev.icode.mobile.domain.voice

/** Purpose of an on-device voice model downloaded into app-private storage (#80). */
enum class LocalModelRole { Vad, TurnDetector, Stt, Tts, Llm }

/** Download archive format used by [LocalModelSpec]. */
enum class LocalModelArchive { SingleFile, TarBz2 }

/** A verified companion file downloaded beside a model archive. */
data class LocalModelFile(
    val relativePath: String,
    val url: String,
    val sha256: String? = null,
    val sizeBytes: Long = 0L,
)

/** Runtime recognizer architecture backing a local STT model in `sherpa-onnx` 2.0.2. */
enum class LocalSttKind { ParakeetNeMo, SenseVoice, Qwen3Asr }

/** Runtime synthesizer architecture backing a local TTS model in `sherpa-onnx` 2.0.2. */
enum class LocalTtsKind { Kokoro, PiperVits }

/** Minimum device RAM tier recommended for smooth offline operation. */
enum class LocalRamTier(val label: String, val minRamGb: Int) {
    Compact("Compact", 4),
    Balanced("Balanced", 6),
    High("High RAM", 8),
}

/** Curated, license-verified on-device voice model definition (#80). */
data class LocalModelSpec(
    val id: String,
    val name: String,
    val role: LocalModelRole,
    val url: String,
    val sha256: String?,
    val archive: LocalModelArchive,
    val sizeMb: Int,
    val ramTier: LocalRamTier,
    val license: String,
    val requiredFiles: List<String>,
    val languages: Set<String> = emptySet(),
    val sttKind: LocalSttKind? = null,
    val ttsKind: LocalTtsKind? = null,
    val speakers: List<String> = emptyList(),
    val recommended: Boolean = false,
    val files: List<LocalModelFile> = emptyList(),
)

/** Live progress of an active on-device model download or extraction. */
data class LocalModelDownloadState(
    val modelId: String,
    val progress: Float? = null,
    val status: String = "",
    val error: String? = null,
)

/** Observable inventory of downloaded local voice models and the active TTS selection (#80). */
data class LocalVoiceInventory(
    val installedIds: Set<String> = emptySet(),
    val activeTtsId: String = LocalModelCatalog.DEFAULT_TTS,
    val downloading: LocalModelDownloadState? = null,
    val diskUsedMb: Int = 0,
)

/**
 * Authoritative catalog of verified on-device VAD, turn-detection, STT, and TTS models (#80).
 * No model weights ship inside the APK; every entry downloads on demand and verifies SHA-256.
 */
object LocalModelCatalog {
    const val VAD_SILERO_ID = "vad-silero-v6.2"
    const val SMART_TURN_ID = "turn-smart-v3.2"
    const val SENSEVOICE_STT = "stt-sensevoice-multi"
    const val PARAKEET_EN_STT = "stt-parakeet-en"
    const val PARAKEET_V3_STT = "stt-parakeet-v3"
    const val QWEN3_ASR_STT = "stt-qwen3-asr"
    const val DEFAULT_TTS = "tts-kokoro-en"
    const val KOKORO_MULTI_TTS = "tts-kokoro-multi"
    const val PIPER_COMPACT_TTS = "tts-piper-en-ljspeech"

    val KOKORO_EN_VOICES: List<String> = LocalVoiceCatalogData.KOKORO_EN_VOICES
    val entries: List<LocalModelSpec> = LocalVoiceCatalogData.entries

    fun byId(id: String): LocalModelSpec? = entries.firstOrNull { it.id == id }

    fun byRole(role: LocalModelRole): List<LocalModelSpec> = entries.filter { it.role == role }

    fun sttModels(): List<LocalModelSpec> = byRole(LocalModelRole.Stt)

    fun ttsModels(): List<LocalModelSpec> = byRole(LocalModelRole.Tts)

    /** Droid's accuracy-first recognizer for the requested language; unknown locales use English. */
    fun recommendedSttFor(languageCode: String?): LocalModelSpec {
        val code = SpeechRules.languageCode(languageCode.orEmpty().ifBlank { java.util.Locale.getDefault().toLanguageTag() })
        val pickedId = when {
            code in setOf("es", "fr", "de", "pt", "it", "ru", "uk", "pl", "nl") -> PARAKEET_V3_STT
            code in setOf("zh", "ja", "ko") -> SENSEVOICE_STT
            code in setOf("hi", "id", "in") -> QWEN3_ASR_STT
            else -> PARAKEET_EN_STT
        }
        return requireNotNull(byId(pickedId))
    }

    fun recommendedTtsFor(languageCode: String, totalRamGb: Int): LocalModelSpec {
        val code = SpeechRules.languageCode(languageCode)
        val pickedId = when {
            code == "en" -> if (totalRamGb >= 5) DEFAULT_TTS else PIPER_COMPACT_TTS
            code in setOf("zh", "ja", "es", "fr", "hi", "it", "pt") -> KOKORO_MULTI_TTS
            else -> DEFAULT_TTS
        }
        return requireNotNull(byId(pickedId))
    }
}
