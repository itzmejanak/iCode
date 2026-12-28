package dev.icode.mobile.domain.voice

/** Purpose of an on-device voice model downloaded into app-private storage (#80). */
enum class LocalModelRole { Vad, TurnDetector, Stt, Tts, Llm }

/** Download archive format used by [LocalModelSpec]. */
enum class LocalModelArchive { SingleFile, FileBundle, TarBz2 }

/** One file belonging to a [LocalModelArchive.FileBundle] model download. */
data class LocalModelFile(
    val relativePath: String,
    val url: String,
    val sha256: String? = null,
    val sizeBytes: Long = 0L,
)

/** Runtime recognizer architecture backing a local STT model in `sherpa-onnx` 2.0.2. */
enum class LocalSttKind { StreamingZipformer, ParakeetNeMo, SenseVoice, Qwen3Asr }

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

/** Observable inventory of downloaded local voice models and active selections (#80). */
data class LocalVoiceInventory(
    val installedIds: Set<String> = emptySet(),
    val activeSttId: String = LocalModelCatalog.DEFAULT_COMPACT_STT,
    val downloading: LocalModelDownloadState? = null,
    val diskUsedMb: Int = 0,
)

/**
 * Authoritative catalog of verified on-device VAD, turn-detection, and STT models (#80).
 * No model weights ship inside the APK; every entry downloads on demand and verifies SHA-256
 * when pinned. Model URLs and empirical profiles draw from k2-fsa/sherpa-onnx and
 * AlexanderDetkov/droid (GPL-3.0).
 */
object LocalModelCatalog {
    const val VAD_SILERO_ID = "vad-silero-v6.2"
    const val SMART_TURN_ID = "turn-smart-v3.2"
    const val DEFAULT_COMPACT_STT = "stt-zipformer-en"
    const val SENSEVOICE_STT = "stt-sensevoice-multi"
    const val PARAKEET_EN_STT = "stt-parakeet-en"
    const val PARAKEET_V3_STT = "stt-parakeet-v3"
    const val QWEN3_ASR_STT = "stt-qwen3-asr"

    private const val SHERPA_ASR = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models"
    private const val ZIPFORMER_EN_BASE =
        "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-en-2023-06-26/resolve/672fbf1b30579d6585301139bb363f42a0ad4a24"

    val entries: List<LocalModelSpec> = listOf(
        LocalModelSpec(
            id = VAD_SILERO_ID,
            name = "Silero VAD v6.2",
            role = LocalModelRole.Vad,
            url = "https://raw.githubusercontent.com/snakers4/silero-vad/v6.2/src/silero_vad/data/silero_vad.onnx",
            sha256 = "1a153a22f4509e292a94e67d6f9b85e8deb25b4988682b7e174c65279d8788e3",
            archive = LocalModelArchive.SingleFile,
            sizeMb = 2,
            ramTier = LocalRamTier.Compact,
            license = "MIT",
            requiredFiles = listOf("silero_vad_v6.2.onnx"),
            recommended = true,
        ),
        LocalModelSpec(
            id = SMART_TURN_ID,
            name = "Pipecat Smart Turn v3.2",
            role = LocalModelRole.TurnDetector,
            url = "https://huggingface.co/pipecat-ai/smart-turn-v3/resolve/f766f81d3cfdf7737ac64aad813d91bbfd56bf93/smart-turn-v3.2-cpu.onnx",
            sha256 = "2bb026316b14a660486a75b1733cd3fbab8c2fd0314dc9af7be49f8cca967e4f",
            archive = LocalModelArchive.SingleFile,
            sizeMb = 9,
            ramTier = LocalRamTier.Compact,
            license = "BSD-2-Clause",
            requiredFiles = listOf("smart-turn-v3.2-cpu.onnx"),
            recommended = true,
        ),
        LocalModelSpec(
            id = DEFAULT_COMPACT_STT,
            name = "Streaming Zipformer EN",
            role = LocalModelRole.Stt,
            url = "$ZIPFORMER_EN_BASE/encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
            sha256 = null,
            archive = LocalModelArchive.FileBundle,
            sizeMb = 70,
            ramTier = LocalRamTier.Compact,
            license = "Apache-2.0",
            requiredFiles = listOf(
                "encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                "decoder-epoch-99-avg-1-chunk-16-left-128.onnx",
                "joiner-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                "tokens.txt",
            ),
            languages = setOf("en"),
            sttKind = LocalSttKind.StreamingZipformer,
            recommended = true,
            files = listOf(
                LocalModelFile(
                    relativePath = "encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                    url = "$ZIPFORMER_EN_BASE/encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                    sha256 = "563fde436d16cf7607cf408cd6b30909819d03162652ef389c2450ced3f45ac1",
                    sizeBytes = 71_083_163L,
                ),
                LocalModelFile(
                    relativePath = "decoder-epoch-99-avg-1-chunk-16-left-128.onnx",
                    url = "$ZIPFORMER_EN_BASE/decoder-epoch-99-avg-1-chunk-16-left-128.onnx",
                    sha256 = "7bf787f90b194b307e5a4ad6a34fadb4e748304c35f78a8d66358a05b13ee6ef",
                    sizeBytes = 2_092_621L,
                ),
                LocalModelFile(
                    relativePath = "joiner-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                    url = "$ZIPFORMER_EN_BASE/joiner-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
                    sha256 = "d944208d660d67c8d72cd2acaeac971fa5ceb8c80e76c1968148846fedd6e297",
                    sizeBytes = 259_335L,
                ),
                LocalModelFile(
                    relativePath = "tokens.txt",
                    url = "$ZIPFORMER_EN_BASE/tokens.txt",
                    sha256 = "49e3c2646595fd907228b3c6787069658f67b17377c60aeb8619c4551b2316fb",
                    sizeBytes = 5_048L,
                ),
            ),
        ),
        LocalModelSpec(
            id = SENSEVOICE_STT,
            name = "SenseVoice Small INT8",
            role = LocalModelRole.Stt,
            url = "$SHERPA_ASR/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2",
            sha256 = null,
            archive = LocalModelArchive.TarBz2,
            sizeMb = 155,
            ramTier = LocalRamTier.Compact,
            license = "FunASR Model License 1.1",
            requiredFiles = listOf("model.int8.onnx", "tokens.txt"),
            languages = setOf("en", "zh", "ja", "ko", "yue"),
            sttKind = LocalSttKind.SenseVoice,
        ),
        LocalModelSpec(
            id = PARAKEET_EN_STT,
            name = "Parakeet Unified EN 0.6B INT8",
            role = LocalModelRole.Stt,
            url = "$SHERPA_ASR/sherpa-onnx-nemo-parakeet-unified-en-0.6b-int8-non-streaming.tar.bz2",
            sha256 = null,
            archive = LocalModelArchive.TarBz2,
            sizeMb = 478,
            ramTier = LocalRamTier.High,
            license = "NVIDIA Open Model License",
            requiredFiles = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
            languages = setOf("en"),
            sttKind = LocalSttKind.ParakeetNeMo,
        ),
        LocalModelSpec(
            id = PARAKEET_V3_STT,
            name = "Parakeet TDT 0.6B v3 INT8",
            role = LocalModelRole.Stt,
            url = "$SHERPA_ASR/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2",
            sha256 = null,
            archive = LocalModelArchive.TarBz2,
            sizeMb = 466,
            ramTier = LocalRamTier.High,
            license = "CC-BY-4.0",
            requiredFiles = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
            languages = setOf("es", "fr", "de", "pt", "it", "ru", "uk", "pl", "nl"),
            sttKind = LocalSttKind.ParakeetNeMo,
        ),
        LocalModelSpec(
            id = QWEN3_ASR_STT,
            name = "Qwen3-ASR 0.6B INT8",
            role = LocalModelRole.Stt,
            url = "$SHERPA_ASR/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25.tar.bz2",
            sha256 = null,
            archive = LocalModelArchive.TarBz2,
            sizeMb = 838,
            ramTier = LocalRamTier.High,
            license = "Apache-2.0",
            requiredFiles = listOf("conv_frontend.onnx", "encoder.int8.onnx", "decoder.int8.onnx", "tokenizer/vocab.json"),
            languages = setOf("hi", "id", "in", "en", "zh", "ja", "ko"),
            sttKind = LocalSttKind.Qwen3Asr,
        ),
    )

    fun byId(id: String): LocalModelSpec? = entries.firstOrNull { it.id == id }

    fun byRole(role: LocalModelRole): List<LocalModelSpec> = entries.filter { it.role == role }

    fun sttModels(): List<LocalModelSpec> = byRole(LocalModelRole.Stt)

    fun recommendedSttFor(languageCode: String, totalRamGb: Int): LocalModelSpec {
        val code = SpeechRules.languageCode(languageCode)
        val pickedId = when {
            code == "en" -> if (totalRamGb >= 8) PARAKEET_EN_STT else DEFAULT_COMPACT_STT
            code in setOf("zh", "ja", "ko", "yue") -> SENSEVOICE_STT
            code in setOf("hi", "id", "in") -> QWEN3_ASR_STT
            code in setOf("es", "fr", "de", "pt", "it", "ru", "uk", "pl", "nl") -> if (totalRamGb >= 6) PARAKEET_V3_STT else DEFAULT_COMPACT_STT
            else -> DEFAULT_COMPACT_STT
        }
        return requireNotNull(byId(pickedId))
    }
}
