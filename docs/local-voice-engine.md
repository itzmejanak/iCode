# Local Voice Engine (Issue #80)

Status: **Phase 1 Complete** (`sherpa-onnx` v2.0.2 + `libicodeturn.so` integrated & 16 KB verified, `V-10` fixed, `FullDuplexAudioSession` + `DualStageBargeIn` + `TurnEndRules` verified on `Infinix X6881`).

This document records the architecture audit, defect register, technology & license comparison (including proven components adapted from [`AlexanderDetkov/droid`](https://github.com/AlexanderDetkov/droid)), and real-device P50/P90/P95 baseline measurements for Issue #80.

---

## 1. Existing Architecture Assessment

Retained iCode foundations reused directly:
- Modular speech provider contracts (`SpeechEngine`, `VoiceEngine`, `SpeechProviders`, `SpeechProviderStore` with Keystore-encrypted keys).
- Direct Ktor-native assistant loop (`NativeAssistantEngine`) with streaming output, tool calling, `AssistantGate`, compaction, and loopback Ollama support.
- Live voice UI shell (`LiveVoiceStage`, `LiveVoiceArcDome`, `LiveVoicePanelStrip`).
- ARM64 NDK r27 CMake build (`app/src/main/cpp/CMakeLists.txt`) with automated 16 KB ELF page alignment enforcement (`CheckPageAlignment` in `app/build.gradle.kts`).

---

## 2. Prioritized Defect Register & Phase 0 Status

| ID | Severity | Defect / Gap | Source Location | Phase 0 Status |
|---|---|---|---|---|
| V-01 | **P0** | Circular deadlock after first TTS sentence: `VoiceState.playbackActive` included `live.phase == Speaking`, while `PipelineLiveSession` awaited `!voice.playbackActive` after setting `Speaking`. | `domain/voice/Voice.kt`, `data/voice/live/PipelineLiveSession.kt` | **Fixed** (split `ttsPlaybackActive` from `playbackActive`; regression test added). |
| V-02 | **P0** | Broken hardware AEC in `StreamingPipeline`: `LiveVoiceCoordinator` entered `MODE_IN_COMMUNICATION`, but `SpeechEngines` and `AndroidVoice` emitted `USAGE_ASSISTANT` instead of `USAGE_VOICE_COMMUNICATION`. | `data/voice/speech/VoiceEngine.kt`, `SpeechEngines.kt`, `AndroidVoice.kt`, `VoiceCoordinator.kt` | **Fixed** (`communication = true` propagates to `VoicePlayer` and `AndroidVoice`). |
| V-03 | **P0** | 560–900 ms speech clipping on barge-in and turn switch (discarded 240 ms trigger frames, slept 120 ms, cold-opened recognizer). | `data/voice/live/PipelineLiveSession.kt`, `FullDuplexAudioSession.kt`, `PcmRingBuffer.kt` | **Partially Fixed (Phase 1)** (600 ms pre-roll ring buffer live; Phase 2 feeds it directly into persistent local STT). |
| V-04 | **P1** | `PipelineLiveSession` read previous turn's `AssistantMessage.Reply` when `assistant.failure != null`, masking errors as stale answers. | `data/voice/live/PipelineLiveSession.kt` | **Fixed** (checks `failure` first, tracks `repliesBefore`, exits loop on error; regression test added). |
| V-05 | **P1** | `VoiceFocus` lacked `OnAudioFocusChangeListener`; no `AudioDeviceCallback`, `ACTION_AUDIO_BECOMING_NOISY`, or API 31+ `setCommunicationDevice` routing. | `data/voice/speech/VoicePlayer.kt`, `data/voice/live/LiveAudioRouter.kt` | **Fixed** (added focus-loss callbacks + `LiveAudioRouter` preferring Bluetooth → Wired → Speaker). |
| V-06 | **P1** | Unbounded TTS channels (`Channel.UNLIMITED`), cold track teardown on every sentence, and click-prone hard flush. | `data/voice/speech/SentenceVoice.kt`, `SocketVoice.kt`, `VoicePlayer.kt` | **Fixed** (bounded capacities 64/128/32, warm `AudioTrack` reuse across `drain()`, mute-before-pause flush, live output RMS tap). |
| V-07 | **P1** | Energy-only barge-in with no non-AEC fallback and no soft-duck false-trigger recovery. | `domain/voice/DualStageBargeIn.kt`, `data/voice/live/PipelineLiveSession.kt`, `VoiceCoordinator.kt` | **Fixed (Phase 1)** (dual-stage duck→interrupt/restore with AEC + non-AEC echo ratio gate and Silero context-window VAD interface). |
| V-08 | **P1** | No offline local STT, natural local TTS, or embedded local LLM runtime. | `data/voice/speech/`, `data/assistant/engine/` | **Planned (Phases 2–4)** (`sherpa-onnx` v2.0.2 + `llama.cpp` JNI). |
| V-09 | **P2** | Sentence splitter broke on abbreviations (`Dr.`, `e.g.`, `a.m.`) and dotted terms; no early opening-clause chunking or speech token normalization. | `domain/voice/SpokenText.kt`, `SpokenTurn.kt` | **Fixed** (abbreviation-safe splitting, `firstClause` emit on long opening clauses, `normalizeForSpeech`). |
| V-10 | **P2** | `LiveVoiceDeviceTest` observed `audioMode=0` immediately after `LiveVoiceIntent.Start` entered `Listening` on Android 14. | `app/src/main/AndroidManifest.xml`, `LiveAudioRouter.kt` | **Fixed & Verified (Phase 1)** (added `MODIFY_AUDIO_SETTINGS`; both `FullDuplexAudioDeviceTest` and `LiveVoiceDeviceTest` now verify `audioMode=3` / `MODE_IN_COMMUNICATION`, restoring to `0` on close). |

---

## 3. Technology & License Comparison (ARM64 + 16 KB Aligned)

Attribution: proven VAD, Smart Turn, and ASR-scheduling designs below will be adapted from [`AlexanderDetkov/droid`](https://github.com/AlexanderDetkov/droid) (**GPL-3.0**, compatible with iCode's GPL-3.0 license).

| Layer | Planned Choice | Alternatives Evaluated | License | Why Chosen / Trade-offs |
|---|---|---|---|---|
| **Runtime (VAD/STT/TTS)** | **`sherpa-onnx` v2.0.2** AAR (pinned SHA-256) | Custom ONNX Runtime build; Vosk | Apache-2.0 | One shared `libonnxruntime.so` for VAD, Smart Turn (`dlopen`), STT, and TTS; excludes unused C/C++ API `.so` libs; checked by `CheckPageAlignment`. |
| **VAD** | **Silero VAD v6.2** (2 MB, 64-sample context prefix) | Silero v4 (ships in sherpa-onnx); RMS energy | MIT | Droid benchmarks showed v4 misses narrowband Bluetooth headset far-field speech (372/466 SLURP fails); v6.2 + 64-sample prefix fixes it (94%/91%). |
| **Turn Detection** | **Pipecat Smart Turn v3.2** (8 MB INT8) via `libturn.so` + English trailing-word/filler guards | Fixed silence timer; LiveKit turn detector | BSD-2-Clause | Runs on sherpa-onnx's existing `libonnxruntime.so` (zero duplicate runtime). LiveKit rejected due to restrictive model license. |
| **Local STT (Dual Profile)** | *Compact:* Streaming Zipformer INT8 / Parakeet 110M / SenseVoice Small · *High Accuracy:* Parakeet Unified EN 0.6B / Parakeet v3 / Qwen3-ASR 0.6B | Whisper.cpp; Moonshine | Apache-2.0 / CC-BY-4.0 / NVIDIA Open Model | Parakeet 0.6B uses ~750 MB RAM (ideal with cloud/Ollama); compact profile leaves RAM headroom when running a local GGUF LLM on 7.5 GB devices. |
| **Local TTS** | **Kokoro-82M INT8** (default English) + curated permissive **Piper VITS** voices (lexicon G2P where available) | Kyutai Pocket TTS; Android TTS | Apache-2.0 (Kokoro) / permissive voice cards | Pocket TTS (used by Droid) is **excluded as default** because its ONNX export README limits it to non-commercial use. Android TTS remains zero-download fallback. |
| **Local LLM** | **Embedded `llama.cpp` JNI** (`AssistantProviderKind.Local`, Q4_K_M GGUFs) | LiteRT-LM; external Ollama | MIT | Full GGUF control, KV prefix cache across turns, native abort callback for <50 ms barge-in stop, compiles inside existing NDK r27 CMake build. Ollama remains supported. |
| **SW AEC Fallback** | **Android HW AEC** primary + optional WebRTC APM (Phase 1) | HW AEC only | Android SDK / BSD-3-Clause | HW AEC is present on `Infinix X6881`, but software fallback protects Bluetooth/budget devices without working HAL echo cancellation. |

---

## 4. Phase 0 Real-Device Baseline (Measured)

**Test environment (measured verbatim):**
- **Device:** `Infinix X6881` (`mt6789` Helio G99, 8 cores, 7.5 GB RAM, 64 GB free `/data`)
- **OS / SDK:** Android 14 (API 34)
- **Audio DSP availability:** `AcousticEchoCanceler=true`, `NoiseSuppressor=true`, `AutomaticGainControl=true`
- **Active live route selected by `LiveAudioRouter`:** `Speaker`
- **Command:** `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=dev.icode.mobile.data.voice.LocalVoiceBaselineDeviceTest,dev.icode.mobile.data.voice.LiveVoiceDeviceTest,dev.icode.mobile.data.voice.VoiceMutualExclusionDeviceTest`
- **Timestamp:** `2026-12-28 21:10` (local)

| Metric | Samples (`n`) | P50 | P90 | P95 | Notes |
|---|---:|---:|---:|---:|---|
| `VoicePlayer.play()` (`USAGE_VOICE_COMMUNICATION`) | 10 | **1 ms** | **1 ms** | **120 ms** | P95 reflects cold `AudioTrack` creation on iteration 1; warm writes are ~1 ms. |
| `VoicePlayer.flush()` (mute + pause + flush) | 10 | **0 ms** | **1 ms** | **2 ms** | Measured software return latency; acoustic tail to be re-measured with mic loopback in Phase 1. |
| `AndroidLiveMicrophone` frame interval (16 kHz, 20 ms target) | 20 | **19 ms** | **36 ms** | **39 ms** | `micAecActive=true` on 16 kHz and 48→24 kHz. P90/P95 jitter motivates `THREAD_PRIORITY_URGENT_AUDIO` in Phase 1. |
| `AndroidVoice` first-audio (`onStart`, `communication=true`) | 5 | **186 ms** | **2,767 ms** | **2,767 ms** | P90/P95 reflects cold OS TTS engine initialization on iteration 1. |
| `AndroidVoice` cancel-to-stop | 5 | **4 ms** | **6 ms** | **6 ms** | Coroutine cancellation + `speech.stop()`. |
| Process PSS before / after | — | **147 MB** | — | **141 MB** | Heap used: **13 MB** (no local model loaded yet). |

*Not yet measured (requires Phases 1–4):* neural STT endpointing/WER, local TTS RTF/inter-sentence gap, embedded LLM TTFT/tok/s, end-to-end speech-end-to-first-audio, real speakerphone false-barge-in rate, and 15-minute thermal/battery run.

---

## 5. Phase 1 Real-Device Verification (`Infinix X6881`, Android 14)

- **Native libraries loaded on ARM64 & verified 16 KB ELF aligned (`checkDebugPageAlignment`):** `libonnxruntime.so`, `libsherpa-onnx-jni.so`, `libicodeturn.so` (unused `libsherpa-onnx-c-api.so` and `libsherpa-onnx-cxx-api.so` excluded).
- **`sherpa-onnx-2.0.2.aar` SHA-256 verified:** `6420cfb86c2ef8462dadd77b2202b7430487bdfb2bc715e9ce2864871209a80e` (cached under ignored `app/libs/`). Note: Gradle's `DownloadVerifiedFile` JVM fetch hit a transient `ConnectException` on GitHub CDN, so `curl` populated the verified cache; adding retry/fallback in `DownloadVerifiedFile` is optional follow-up.
- **Audio mode (`V-10`):** `FullDuplexAudioTest`: `AudioManager mode=3 route=Speaker (MODE_IN_COMMUNICATION=3)`, restored to `audioMode=0` after `router.close()`. `LiveVoiceDeviceTest`: `LiveVoice started phase=Listening audioMode=3 error=null`, restored to `audioMode=0` on stop.
- **`FullDuplexAudioSession` (30 × 32 ms @ 16 kHz, `THREAD_PRIORITY_URGENT_AUDIO`):**
  - Pre-roll captured: **9,600 samples (600 ms)**
  - Hardware DSP: **`aec=true, ns=true, agc=true`**
  - Frame interval (`n=29`): **P50=38 ms, P90=41 ms, P95=41 ms** (**3 ms P50→P95 spread**, down from **20 ms** spread in Phase 0 `AndroidLiveMicrophone` `19→39 ms`).
- **Phase 1 `LocalVoiceBaseline` snapshot (same run):** `playerWrite` P50=1 ms / P90=10 ms / P95=188 ms; `playerFlush` P50=0 ms / P90=1 ms / P95=3 ms; `androidTtsFirstAudio` (warm OS TTS) P50=186 ms / P90=281 ms / P95=281 ms; `androidTtsStop` P50=6 ms / P90=7 ms / P95=7 ms; PSS **149→150 MB**, heap **16 MB**.

---

## 6. Verification Status

- `./tools/check-ui-consistency.sh` — **PASSED**
- `./tools/check-backend-consistency.sh` — **PASSED**
- `./gradlew :app:testDebugUnitTest` — **334 files, 2,053 tests, 0 failures, 0 errors, 1 skipped** (includes `TurnEndRulesTest` matching `turn_features.txt` reference within `< 2e-3f`, `DualStageBargeInTest`, `PcmRingBufferTest`, `SileroVadDetectorTest`)
- `./gradlew :app:lintDebug :app:checkDebugPageAlignment :app:assembleDebug` — **PASSED**
- `./gradlew :app:connectedDebugAndroidTest` (`FullDuplexAudioDeviceTest`, `LiveVoiceDeviceTest`, `VoiceMutualExclusionDeviceTest`, `LocalVoiceBaselineDeviceTest`) — **PASSED** on `Infinix X6881` (Android 14)

## 7. Next Phase

**Phase 2:** Build `LocalModelCatalog` / `LocalModelStore` (atomic SHA-256 + `tar.bz2` installer under `filesDir/local-models/` with RAM-tier badges and idle eviction) and `LocalSpeechEngine : SpeechEngine` (`SpeechProviderKind.Local`) with Droid's adaptive non-overlapping partial scheduler across both *Compact* (`Streaming Zipformer` / `Parakeet 110M` / `SenseVoice Small`) and *High-Accuracy* (`Parakeet Unified EN 0.6B` / `Parakeet v3` / `Qwen3-ASR 0.6B`) profiles, wired directly to `FullDuplexAudioSession`'s pre-roll + Silero VAD v6.2 + Smart Turn v3.2 (`SmartTurnEngine`).
