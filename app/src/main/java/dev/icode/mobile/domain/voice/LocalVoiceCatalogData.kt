package dev.icode.mobile.domain.voice

/**
 * The SHA-256-pinned model entries behind [LocalModelCatalog] (#80).
 * Model URLs and empirical profiles draw from k2-fsa/sherpa-onnx and AlexanderDetkov/droid (GPL-3.0).
 */
internal object LocalVoiceCatalogData {
    private const val SHERPA_ASR = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models"
    private const val SHERPA_TTS = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models"

    private val LEXICON_EN_US = LocalModelFile(
        relativePath = "lexicon-en-us.txt",
        url = "$SHERPA_TTS/lexicon-en-us.txt",
        sha256 = "8b67ae549a465eee78f92ecb74644ad90c3c58ce65f19c68baf85878a10ef73a",
        sizeBytes = 6_305_773L,
    )

    val entries: List<LocalModelSpec> = listOf(
        LocalModelSpec(
            id = LocalModelCatalog.SMART_TURN_ID,
            name = "Pipecat Smart Turn v3.2",
            role = LocalModelRole.TurnDetector,
            url = "https://huggingface.co/pipecat-ai/smart-turn-v3/resolve/f766f81d3cfdf7737ac64aad813d91bbfd56bf93/smart-turn-v3.2-cpu.onnx",
            sha256 = "2bb026316b14a660486a75b1733cd3fbab8c2fd0314dc9af7be49f8cca967e4f",
            archive = LocalModelArchive.SingleFile,
            sizeMb = 9,
            requiredFiles = listOf("smart-turn-v3.2-cpu.onnx"),
        ),
        LocalModelSpec(
            id = LocalModelCatalog.SENSEVOICE_STT,
            name = "SenseVoice Small INT8",
            role = LocalModelRole.Stt,
            url = "$SHERPA_ASR/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2",
            sha256 = "7d1efa2138a65b0b488df37f8b89e3d91a60676e416f515b952358d83dfd347e",
            archive = LocalModelArchive.TarBz2,
            sizeMb = 155,
            requiredFiles = listOf("model.int8.onnx", "tokens.txt"),
            languages = setOf("zh", "yue", "ja", "ko"),
            sttKind = LocalSttKind.SenseVoice,
        ),
        LocalModelSpec(
            id = LocalModelCatalog.PARAKEET_EN_STT,
            name = "Parakeet Unified EN 0.6B INT8",
            role = LocalModelRole.Stt,
            url = "$SHERPA_ASR/sherpa-onnx-nemo-parakeet-unified-en-0.6b-int8-non-streaming.tar.bz2",
            sha256 = "b27b56caa981ab573c6768ba1fb54a00775b34634ac69d8950059f0b3f790eeb",
            archive = LocalModelArchive.TarBz2,
            sizeMb = 478,
            requiredFiles = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
            languages = setOf("en"),
            sttKind = LocalSttKind.ParakeetNeMo,
        ),
        LocalModelSpec(
            id = LocalModelCatalog.PARAKEET_V3_STT,
            name = "Parakeet TDT 0.6B v3 INT8",
            role = LocalModelRole.Stt,
            url = "$SHERPA_ASR/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2",
            sha256 = "45894326b0394a80b928be7f80dad937e94275acd0ebbd8de356c95f4d539f9d",
            archive = LocalModelArchive.TarBz2,
            sizeMb = 466,
            requiredFiles = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
            // Its model card's languages; English has a better one of its own.
            languages = setOf(
                "bg", "cs", "da", "de", "el", "es", "et", "fi", "fr", "hr", "hu", "it", "lt",
                "lv", "mt", "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "uk",
            ),
            sttKind = LocalSttKind.ParakeetNeMo,
        ),
        LocalModelSpec(
            id = LocalModelCatalog.QWEN3_ASR_STT,
            name = "Qwen3-ASR 0.6B INT8",
            role = LocalModelRole.Stt,
            url = "$SHERPA_ASR/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25.tar.bz2",
            sha256 = "393f8a14e2f5fb96746aaab342997a40641001fbd5bf9592a080a8329178ee96",
            archive = LocalModelArchive.TarBz2,
            sizeMb = 838,
            requiredFiles = listOf("conv_frontend.onnx", "encoder.int8.onnx", "decoder.int8.onnx", "tokenizer/vocab.json"),
            // Those no other model here knows; Android writes Indonesian "in", and Filipino sometimes "tl".
            languages = setOf("hi", "id", "in", "ar", "th", "vi", "tr", "ms", "fil", "tl", "fa", "mk"),
            sttKind = LocalSttKind.Qwen3Asr,
        ),
        LocalModelSpec(
            id = LocalModelCatalog.KOKORO_EN_TTS,
            short = "Kokoro",
            name = "Kokoro-82M EN INT8",
            role = LocalModelRole.Tts,
            url = "$SHERPA_TTS/kokoro-int8-en-v0_19.tar.bz2",
            sha256 = "c9f0dd393615805b0bab050c340834d5e684e732aec91c0e860cd30e982c08bd",
            archive = LocalModelArchive.TarBz2,
            sizeMb = 104,
            requiredFiles = listOf("model.int8.onnx", "voices.bin", "tokens.txt", "lexicon-en-us.txt"),
            languages = setOf("en"),
            ttsKind = LocalTtsKind.Kokoro,
            speakers = listOf(
                "af", "af_bella", "af_nicole", "af_sarah", "af_sky", "am_adam", "am_michael",
                "bf_emma", "bf_isabella", "bm_george", "bm_lewis",
            ),
            files = listOf(LEXICON_EN_US),
        ),
        LocalModelSpec(
            id = LocalModelCatalog.KOKORO_MULTI_TTS,
            short = "Kokoro Multi",
            name = "Kokoro-82M Multi INT8",
            role = LocalModelRole.Tts,
            url = "$SHERPA_TTS/kokoro-int8-multi-lang-v1_0.tar.bz2",
            sha256 = "986f8279096a8feeba7debbb229c9d878cb52caed46ad53279b2a0557bf121d7",
            archive = LocalModelArchive.TarBz2,
            sizeMb = 126,
            requiredFiles = listOf("model.int8.onnx", "voices.bin", "tokens.txt", "lexicon-us-en.txt", "lexicon-zh.txt"),
            // The languages whose pronunciation data it is downloaded with.
            languages = setOf("en", "zh"),
            ttsKind = LocalTtsKind.Kokoro,
            speakers = listOf(
                "af_alloy", "af_aoede", "af_bella", "af_heart", "af_jessica",
                "af_kore", "af_nicole", "af_nova", "af_river", "af_sarah", "af_sky",
            ),
        ),
        LocalModelSpec(
            id = LocalModelCatalog.PIPER_TTS,
            short = "Piper",
            name = "Piper LJSpeech EN INT8",
            role = LocalModelRole.Tts,
            url = "$SHERPA_TTS/vits-piper-en_US-ljspeech-medium-int8.tar.bz2",
            sha256 = "24dc3bd77dd48c291e52c297878d3437c9492f245d823d7f6a06c4bbb67f4b6b",
            archive = LocalModelArchive.TarBz2,
            sizeMb = 26,
            requiredFiles = listOf("en_US-ljspeech-medium.onnx", "tokens.txt", "lexicon-en-us.txt"),
            languages = setOf("en"),
            ttsKind = LocalTtsKind.PiperVits,
            files = listOf(LEXICON_EN_US),
        ),
    )
}
