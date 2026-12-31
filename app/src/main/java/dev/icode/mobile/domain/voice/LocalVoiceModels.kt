package dev.icode.mobile.domain.voice

import dev.icode.mobile.domain.ByteSize

/** What an on-device voice model downloaded into app-private storage is for (#80). */
enum class LocalModelRole { TurnDetector, Stt, Tts }

/** Download archive format used by [LocalModelSpec]. */
enum class LocalModelArchive { SingleFile, Gz, TarBz2 }

/** A verified companion file downloaded beside a model archive. */
data class LocalModelFile(
    val relativePath: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long = 0L,
)

/** What runs a recognizer: iCode's own TinyASR, or an architecture of `sherpa-onnx` 2.0.2. */
enum class LocalSttKind(
    /** What people know it as, whichever its languages. */
    val label: String,
) {
    TinyAsr("TinyASR"),
    ParakeetNeMo("Parakeet"),
    SenseVoice("SenseVoice"),
    Qwen3Asr("Qwen3-ASR"),
}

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
    private val short: String? = null,
) {
    /** What people know it as: "TinyASR", whichever its languages, or "Kokoro". */
    val label: String get() = short ?: sttKind?.label ?: name

    /** It hears or speaks the language of [tag] (BCP-47). */
    fun knows(tag: String): Boolean = SpeechRules.languageCode(tag) in languages
}

/** Live progress of an active on-device model download or extraction. */
data class LocalModelDownloadState(
    val modelId: String,
    val progress: Float? = null,
    val status: String = "",
    /** All there is to download, in MB; 0 until that is known. */
    val totalMb: Int = 0,
    val error: String? = null,
    /** It has its turn after what is coming now. */
    val waiting: Boolean = false,
) {
    /** Bytes are still coming: one that failed waits on the user, and holds up no other. */
    val running: Boolean get() = error == null && !waiting

    /** How far it is, as every place that shows it says it: "23 of 41 MB", else what is being done. */
    val words: String
        get() = if (progress != null && totalMb > 0) "${(progress * totalMb).toInt()} of ${ByteSize.fromMegabytes(totalMb)}" else status
}

/** How a voice model stands: what every row, card and question about it goes by. */
sealed interface ModelStanding {
    data object Here : ModelStanding

    /** Not here: [mb] to download, with what it needs. */
    data class ToGet(val mb: Int) : ModelStanding

    data class Coming(val words: String, val fraction: Float?) : ModelStanding

    /** Its download stopped, for [reason]; what has come is kept. */
    data class Failed(val reason: String, val fraction: Float?) : ModelStanding
}

/** The on-device voice models that are here, and those asked for (#80). */
data class LocalVoiceInventory(
    val installedIds: Set<String> = emptySet(),
    /** In the order they were asked for: the one coming, those after it, and those that failed. */
    val downloads: List<LocalModelDownloadState> = emptyList(),
) {
    /** The one coming now. */
    val downloading: LocalModelDownloadState? get() = downloads.firstOrNull { it.running }

    /** [spec] is here with everything it needs. */
    fun ready(spec: LocalModelSpec): Boolean = missing(spec).isEmpty()

    fun standing(spec: LocalModelSpec): ModelStanding {
        val download = downloads.firstOrNull { it.modelId == spec.id }
        return when {
            ready(spec) -> ModelStanding.Here
            download == null -> ModelStanding.ToGet(missingMb(spec))
            download.error != null -> ModelStanding.Failed(download.error, download.progress)
            else -> ModelStanding.Coming(download.words, download.progress)
        }
    }

    /** The recognizer a provider that chose [chosen] hears [language] (a BCP-47 tag) with; null when none knows it. */
    fun hearingModel(chosen: String?, language: String): LocalModelSpec? =
        LocalModelCatalog.hearingFor(chosen, language) { it.id in installedIds }

    /** The recognizer to show for [language]: the one [chosen] where it knows it, here or not, else the one that hears. */
    fun shownModel(chosen: String?, language: String): LocalModelSpec? =
        LocalModelCatalog.knowing(language).firstOrNull { it.id == chosen } ?: hearingModel(chosen, language)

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

    /** TinyASR first: the recognizer a language begins with is the first that knows it. */
    val entries: List<LocalModelSpec> = TinyAsrModels.entries + LocalVoiceCatalogData.entries

    /** What hears English. */
    val ENGLISH_STT: String = TinyAsrModels.entries.first().id

    fun byId(id: String): LocalModelSpec? = entries.firstOrNull { it.id == id }

    fun sttModels(): List<LocalModelSpec> = entries.filter { it.role == LocalModelRole.Stt }

    fun ttsModels(): List<LocalModelSpec> = entries.filter { it.role == LocalModelRole.Tts }

    /** The voice model to read with: the one [chosen], else one that is [here], else the one to download first. */
    fun voiceFor(chosen: String?, here: (LocalModelSpec) -> Boolean): LocalModelSpec =
        ttsModels().run { firstOrNull { it.id == chosen } ?: firstOrNull(here) ?: first { it.id == DEFAULT_TTS } }

    /** What [spec] is downloaded with: a recognizer needs Smart Turn to know a pause from the end. */
    fun partsOf(spec: LocalModelSpec): List<LocalModelSpec> =
        if (spec.role == LocalModelRole.Stt) listOfNotNull(byId(SMART_TURN_ID), spec) else listOf(spec)

    /** Every recognizer that knows the language of [tag], the one to begin with first; empty when none does. */
    fun knowing(tag: String): List<LocalModelSpec> =
        SpeechRules.languageCode(tag).let { code -> sttModels().filter { code in it.languages } }

    /**
     * The recognizer to hear [language] with, null when none knows it: the one [chosen], else one that is
     * [here] — a model someone downloaded stays in use when a smaller one comes out — else the first.
     */
    fun hearingFor(chosen: String?, language: String, here: (LocalModelSpec) -> Boolean): LocalModelSpec? =
        knowing(language).run {
            firstOrNull { it.id == chosen && here(it) } ?: firstOrNull(here) ?: firstOrNull { it.id == chosen } ?: firstOrNull()
        }
}
