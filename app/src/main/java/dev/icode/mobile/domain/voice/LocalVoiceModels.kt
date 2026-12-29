package dev.icode.mobile.domain.voice

/** What an on-device voice model downloaded into app-private storage is for (#80). */
enum class LocalModelRole { TurnDetector, Stt, Tts }

/** Download archive format used by [LocalModelSpec]. */
enum class LocalModelArchive { SingleFile, TarBz2 }

/** A verified companion file downloaded beside a model archive. */
data class LocalModelFile(
    val relativePath: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long = 0L,
)

/** Runtime recognizer architecture backing a local STT model in `sherpa-onnx` 2.0.2. */
enum class LocalSttKind { ParakeetNeMo, SenseVoice, Qwen3Asr }

/** Runtime synthesizer architecture backing a local TTS model in `sherpa-onnx` 2.0.2. */
enum class LocalTtsKind { Kokoro, PiperVits }

/** Curated on-device voice model (#80); its licence is recorded in THIRD_PARTY_NOTICES.md. */
data class LocalModelSpec(
    val id: String,
    val name: String,
    val role: LocalModelRole,
    val url: String,
    val sha256: String,
    val archive: LocalModelArchive,
    val sizeMb: Int,
    val requiredFiles: List<String>,
    /** The languages it hears or speaks, as ISO 639 codes. */
    val languages: Set<String> = emptySet(),
    val sttKind: LocalSttKind? = null,
    val ttsKind: LocalTtsKind? = null,
    /** Its voices by name, in its own order; empty when it has only one. */
    val speakers: List<String> = emptyList(),
    val files: List<LocalModelFile> = emptyList(),
)

/** Live progress of an active on-device model download or extraction. */
data class LocalModelDownloadState(
    val modelId: String,
    val progress: Float? = null,
    val status: String = "",
    /** All there is to download, in MB; 0 until that is known. */
    val totalMb: Int = 0,
    val error: String? = null,
) {
    /** Bytes are still coming: one that failed waits on the user, and holds up no other. */
    val running: Boolean get() = error == null
}

/** The on-device voice models that are here, and the one coming (#80). */
data class LocalVoiceInventory(
    val installedIds: Set<String> = emptySet(),
    val downloading: LocalModelDownloadState? = null,
) {
    /** [spec] is here with everything it needs. */
    fun ready(spec: LocalModelSpec): Boolean = missing(spec).isEmpty()

    /** The voice model a provider that chose [chosen] reads with. */
    fun voiceModel(chosen: String?): LocalModelSpec = LocalModelCatalog.voiceFor(chosen) { it.id in installedIds }

    /** What is still to be downloaded for [spec], in MB. */
    fun missingMb(spec: LocalModelSpec): Int = missing(spec).sumOf { it.sizeMb }

    private fun missing(spec: LocalModelSpec) = LocalModelCatalog.partsOf(spec).filterNot { it.id in installedIds }
}

/**
 * The on-device recognizers and voices (#80). Their weights never ship inside the APK: each is
 * downloaded when the user asks for it and used only once its SHA-256 matches.
 */
object LocalModelCatalog {
    const val SMART_TURN_ID = "turn-smart-v3.2"
    const val SENSEVOICE_STT = "stt-sensevoice-multi"
    const val PARAKEET_EN_STT = "stt-parakeet-en"
    const val PARAKEET_V3_STT = "stt-parakeet-v3"
    const val QWEN3_ASR_STT = "stt-qwen3-asr"
    const val KOKORO_EN_TTS = "tts-kokoro-en"
    const val KOKORO_MULTI_TTS = "tts-kokoro-multi"
    const val PIPER_TTS = "tts-piper-en-ljspeech"

    /** Piper starts in about 2 s on a mid-range phone and leaves no gaps; Kokoro took 9 s there (docs/local-voice-engine.md). */
    const val DEFAULT_TTS = PIPER_TTS

    val entries: List<LocalModelSpec> = LocalVoiceCatalogData.entries

    fun byId(id: String): LocalModelSpec? = entries.firstOrNull { it.id == id }

    fun sttModels(): List<LocalModelSpec> = entries.filter { it.role == LocalModelRole.Stt }

    fun ttsModels(): List<LocalModelSpec> = entries.filter { it.role == LocalModelRole.Tts }

    /** The voice model to read with: the one [chosen], else one that is [here], else the one to download first. */
    fun voiceFor(chosen: String?, here: (LocalModelSpec) -> Boolean): LocalModelSpec =
        ttsModels().run { firstOrNull { it.id == chosen } ?: firstOrNull(here) ?: first { it.id == DEFAULT_TTS } }

    /** What [spec] is downloaded with: a recognizer needs Smart Turn to know a pause from the end. */
    fun partsOf(spec: LocalModelSpec): List<LocalModelSpec> =
        if (spec.role == LocalModelRole.Stt) listOfNotNull(byId(SMART_TURN_ID), spec) else listOf(spec)

    /**
     * The recognizer that knows [language] (a BCP-47 tag); null when none does. Without one it is the
     * [phone]'s, or English where none knows that.
     */
    fun sttFor(language: String?, phone: String): LocalModelSpec? =
        if (language.isNullOrBlank()) knowing(phone) ?: byId(PARAKEET_EN_STT) else knowing(language)

    private fun knowing(tag: String): LocalModelSpec? =
        SpeechRules.languageCode(tag).let { code -> sttModels().firstOrNull { code in it.languages } }
}
