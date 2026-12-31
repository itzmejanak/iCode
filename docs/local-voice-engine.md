# Local Voice Engine (Issue #80)

Status: **Phases 0–3 implemented.** iCode listens with TinyASR by default, with Parakeet / SenseVoice / Qwen3 as the larger choice, and speaks with offline Kokoro / Piper ([how it works now](#8-how-it-works-now)). Sections 1–7 are the record of how it came to be. The older Zipformer result below is retained only as a historical speed baseline. Embedded local LLM work (Phase 4) and final UI/device benchmarks remain.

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
| V-03 | **P0** | 560–900 ms speech clipping on barge-in and turn switch (discarded 240 ms trigger frames, slept 120 ms, cold-opened recognizer). | `data/voice/live/PipelineLiveSession.kt`, `SharedCapture.kt`, `LocalSpeechEngine.kt` | **Fixed** (one microphone for every listener; who joins while it is open also gets the 600 ms before). |
| V-04 | **P1** | `PipelineLiveSession` read previous turn's `AssistantMessage.Reply` when `assistant.failure != null`, masking errors as stale answers. | `data/voice/live/PipelineLiveSession.kt` | **Fixed** (checks `failure` first, tracks `repliesBefore`, exits loop on error; regression test added). |
| V-05 | **P1** | `VoiceFocus` lacked `OnAudioFocusChangeListener`; no `AudioDeviceCallback`, `ACTION_AUDIO_BECOMING_NOISY`, or API 31+ `setCommunicationDevice` routing. | `data/voice/speech/VoicePlayer.kt`, `data/voice/live/LiveAudioRouter.kt` | **Fixed** (added focus-loss callbacks + `LiveAudioRouter` preferring Bluetooth → Wired → Speaker). |
| V-06 | **P1** | Unbounded TTS channels (`Channel.UNLIMITED`), cold track teardown on every sentence, and click-prone hard flush. | `data/voice/speech/SentenceVoice.kt`, `SocketVoice.kt`, `VoicePlayer.kt` | **Fixed** (bounded capacities 64/128/32, warm `AudioTrack` reuse across `drain()`, mute-before-pause flush, live output RMS tap). |
| V-07 | **P1** | Energy-only barge-in with no non-AEC fallback and no soft-duck false-trigger recovery. | `domain/voice/DualStageBargeIn.kt`, `data/voice/live/PipelineLiveSession.kt`, `VoiceCoordinator.kt` | **Fixed (Phase 1)** (dual-stage duck→listen/restore with AEC + non-AEC echo ratio gate; a sound only asks for the words, see [Live conversation](voice-and-phone-control.md#live-conversation)). |
| V-08 | **P1** | No offline local STT, natural local TTS, or embedded local LLM runtime. | `data/voice/speech/`, `data/voice/local/`, `data/assistant/engine/` | **In Progress** (accuracy-first local STT and streaming local TTS implemented; embedded LLM remains Phase 4). |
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
| **Local STT (automatic, one model per device language)** | English/unsupported locales: Parakeet Unified EN 0.6B; European languages: Parakeet TDT v3; Chinese/Japanese/Korean: SenseVoice Small; Hindi/Indonesian: Qwen3-ASR 0.6B | Whisper.cpp; Moonshine | NVIDIA Open Model / CC-BY-4.0 / FunASR Model License 1.1 / Apache-2.0 | Droid's language routing is kept automatic. Model choice follows the configured speech language or phone locale; no STT model picker or RAM-based downgrade. The selected model downloads on demand; installed language models remain cached for quick language switching. |
| **Local TTS** | **Piper LJSpeech INT8** (offered first: about 2 s to the first sound on the test phone, no gaps) + **Kokoro-82M INT8** (more natural, but 8.9 s to the first sound and gaps up to 4.5 s there) | Kyutai Pocket TTS; Android TTS | Apache-2.0 (Kokoro) / permissive voice cards | Pocket TTS (used by Droid) is **excluded as default** because its ONNX export README limits it to non-commercial use. Android TTS remains zero-download fallback. |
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

## 6. Phase 2 Real-Device Verification (`Infinix X6881`, Android 14)

> The Zipformer measurements in this section describe the previous implementation only. They are not evidence for the new Droid lineup.

- **Previous download & integrity verification:**
  - The removed `stt-zipformer-en` implementation used a SHA-256-pinned 70 MB bundle from `csukuangfj/sherpa-onnx-streaming-zipformer-en-2023-06-26`, commit `672fbf1b30579d6585301139bb363f42a0ad4a24`.
  - The retained Droid models are SHA-256-pinned `.tar.bz2` archives: SenseVoice 155 MB, Parakeet Unified EN 478 MB, Parakeet TDT v3 466 MB, and Qwen3-ASR 838 MB.
  - `LocalModelDownloader` uses `HttpURLConnection` (matching `PinnedDownload`) with kernel-level `connectTimeout=20_000` / `readTimeout=20_000` (`SO_TIMEOUT`), manual redirects preserving `Range`, cancellation-safe `disconnect()`, bounded HTTP `Range` resume (up to 6 attempts), and post-download `hexDigestOf(..., DigestAlgorithm.Sha256)` verification.
  - Historical: all 4 Zipformer files (70 MB) downloaded in **16.4 s**. The accuracy-first Parakeet/Qwen model download and warm-load costs need fresh device measurements.
- **Operational finding — Android 14 / Transsion cgroup v2 freezer:**
  - Headless background downloads (`am instrument` without a foreground Activity or perceptible FGS, `pssProcState=4`) were frozen by the kernel into `__refrigerator` (`DefaultDispatch`, `OkHttp Connecti`, `Okio Watchdog`) ~13 s after launch, halting even `SO_TIMEOUT` wakeups.
  - Bringing `MainActivity` to foreground in `LocalSttDeviceTest` eliminated the freeze immediately; **Phase 5 UI downloads must run inside a foreground service** so switching apps or locking the screen cannot freeze user-initiated downloads.
- **Historical Zipformer offline inference (`LocalSttDeviceTest`, `2026-12-28 22:19:10`):**
  - `LOCAL_STT vad(p50=0ms,p95=5ms,silenceP=0.005) | turn(p50=171ms,p95=466ms,prob=0.987) | zipformer(load=7136ms,decode=1958ms,audio=6.63s,rtf=0.296) | diskMb=81 pssMb=421 text="AFTER EARLY NIGHTFALL THE YELLOW LAMPS WOULD LIGHT UP HERE AND THERE THE SQUALID QUARTER OF THE BROTHELS"`
  - `Silero VAD v6.2`: **P50=0 ms / P95=5 ms**, silence probability **0.005**.
  - `Pipecat Smart Turn v3.2` (`libicodeturn.so`): **P50=171 ms / P95=466 ms**, completion probability **0.987** (P95 reflects cold first inference).
  - `Streaming Zipformer EN INT8` (`sherpa-onnx` 2.0.2): cold load **7,136 ms**, decode **1,958 ms** for **6.63 s** speech (**RTF=0.296**, ~3.4× faster than real time). This smaller model has been removed from the STT lineup.
  - On-disk footprint: **81 MB** (`vad-silero-v6.2` + `turn-smart-v3.2` + `stt-zipformer-en`). Process PSS (with `MainActivity` + loaded recognizer): **421 MB**.
- **Phase 1 regression suites (same run, `2026-12-28 22:19:11`–`22:19:14`):**
  - `FullDuplexAudioDeviceTest`: **PASSED** (`mode=3 route=Speaker`, `preRollSamples=9600`, `interval(n=29): p50=39ms, p90=41ms, p95=45ms`, `dsp=aec:true,ns:true,agc:true`, restored `audioMode=0`).
  - `LiveVoiceDeviceTest`: **PASSED** (`LiveVoice started phase=Listening audioMode=3 error=null`, restored `audioMode=0`).
  - `VoiceMutualExclusionDeviceTest`: **PASSED**.

*Phase 1 review polish included in Phase 2 commit:* `VoiceOutput.currentRms` raw unclamped linear RMS replaces clamped perceptual inverse in `DualStageBargeIn` (fixing no-AEC echo gate saturation at `-12 dBFS`); `SmartTurnEngine.completeProbability()` and idempotent `close()` guarded by `lock` + `closed`.

---

## 7. Verification Status

- `./tools/check-ui-consistency.sh` — **PASSED**
- `./tools/check-backend-consistency.sh` — **PASSED**
- Debug unit suite after the voice clean-up (2026-12-29) — **PASSED**, 2,111 tests, 0 failures, 0 errors, 1 skipped. The device tests compile against the new code and have not been run since.
- `./gradlew :app:lintDebug :app:assembleDebug` — **PASSED**, no lint errors. The shrunk (R8) staging build of 1.4.0 was run on a phone on 2026-12-30: first start with the Linux setup, terminal, settings, and a Piper voice downloaded and heard. On-device listening was not tried in it.
- Earlier Phase 1/2 device suites (`LocalSttDeviceTest`, `FullDuplexAudioDeviceTest`, `LiveVoiceDeviceTest`, `VoiceMutualExclusionDeviceTest`) — **PASSED** on `Infinix X6881` (Android 14); the current review fixes were verified by unit tests and builds, not a fresh device-test run.

## 8. How it works now

**One microphone.** `FullDuplexAudioSession` captures 16 kHz frames with echo cancellation, and scores each with Silero VAD v6.2, which ships in the APK (2 MB). `SharedCapture` gives them to every listener at once: the first opens the microphone, the last closes it. Over a playing video a second one gives the words ([why](voice-and-phone-control.md)).

**Listening.** `LocalModelCatalog.hearingFor` picks the recognizer by language: TinyASR (Rust, `third_party/tinyasr`, behind `libicodeasr.so`) where it knows it, else a larger one. A larger model someone chose stays theirs. A language none knows is said to be unknown instead of being heard as English, the phone's own too. How a model stands (here, to get, coming, cut off) is one rule, `LocalVoiceInventory.standing`, for every row and question about it. `LocalHearing` transcribes at each pause and about once a second, and ends the turn by how it sounds (Smart Turn) and how it reads (`TurnEndRules`). On a phone too slow to have the transcript in time, the turn waits for it.

**Speaking.** `LocalSynthesis` is one more `Synthesis` behind `SentenceVoice`, like every cloud voice that works by the sentence. The voice model is the provider's own setting; with none chosen, one that is downloaded speaks. Until the chosen one is here, the phone's own voice reads.

**Models.** A recognizer is downloaded together with Smart Turn as one download. One comes at a time; another asked for meanwhile waits its turn, and the rows say after which. A download that is stopped or fails goes on from where it was. Room on the phone is checked first. What earlier versions left behind is deleted at start. `IdleRelease` lets a loaded model go after three minutes without use, or when Android asks for memory.

**TinyASR, measured.** On `Infinix X6881`, with a small test program outside iCode and 50 short LibriSpeech recordings: 3.0 % of 1,084 English words wrong, no recording lost, about 12.5 times the speed of speech on a big core, 0.8 s to load, 96 MB of memory at most. Two threads are used. Only English was measured; how well the other languages are heard is not known to us yet.

**Not measured yet.** The figures in sections 4–6 are of earlier code. TinyASR inside iCode with a live microphone, Parakeet, Qwen3-ASR and SenseVoice speed, false interruptions on a speakerphone, and a long conversation's heat and battery use still need a run on a phone.
