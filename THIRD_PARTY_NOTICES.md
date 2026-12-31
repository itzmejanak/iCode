# Third-party notices

iCode is licensed under GPL-3.0, but it includes, links to, or downloads components under other terms. This file is a notice and provenance index. It is not a replacement for the referenced license texts, a complete inventory of every transitive dependency, or a legal compatibility conclusion.

Versions and identifiers below reflect the current source and local artifact metadata. Distributors must review the corresponding source, license, notice, source-offer, relinking, and attribution requirements for the exact release they ship. Remaining release-audit work is tracked in [`docs/roadmap.md`](docs/roadmap.md).

## Native code and vendored sources

| Component | Repository location or source | License record |
|---|---|---|
| PRoot 5.1.107.92, Termux fork | `third_party/proot` Git submodule; <https://github.com/termux/proot> | `third_party/proot/COPYING` (GPL-2.0-only) |
| libandroid-shmem | `third_party/libandroid-shmem` Git submodule; <https://github.com/termux/libandroid-shmem> | `third_party/libandroid-shmem/LICENSE` (BSD-3-Clause) |
| talloc 2.4.3 | `third_party/talloc` | `third_party/talloc/LICENSE` and the source headers (LGPL-3.0-or-later) |
| Termux terminal JNI | `third_party/termux-terminal-jni` | Apache-2.0; provenance and license explanation in its `README.md` |
| Termux terminal emulator 0.118.3, including iCode changes | `third_party/termux-terminal-emulator` | `third_party/termux-terminal-emulator/LICENSE-termux-app.md` and `README.md` (Apache-2.0 exception for terminal libraries) |
| RaTeX 0.1.15 native library | `third_party/ratex` | `app/src/main/resources/licenses/RaTeX.txt` |
| TinyASR, commit `c2e03f26442ab2e4b9e14c3919a85eede2f86d84` (in `libicodeasr.so`) | `third_party/tinyasr`; <https://github.com/dkaraush/tinyasr> | `third_party/tinyasr/LICENSE` (Apache-2.0) |
| AntiGem coding-agent bridge Go packages (trimmed) | `agentd/pkg/`; <https://github.com/antigem/antigem> | `agentd/NOTICE` and `LICENSE` (GPL-3.0) |
| ONNX Runtime 1.28 C API headers (`libicodeturn.so` bridge) | `app/src/main/cpp/onnxruntime/` | MIT |
| Adapted local voice implementation (`Speech.kt`, `Voice.kt` model routing and ASR scheduling; `Turn.kt` turn rules; `icode_turn.c`, `TurnEndRules.kt`, `SileroVadDetector.kt`) | Adapted from <https://github.com/AlexanderDetkov/droid> at commit `e6ddc2b8519e2933677df0ee33e001664e7bb234` | GPL-3.0 |

The native build copies PRoot and libandroid-shmem into the build directory and applies `third_party/patches/<component>/*.patch`. The checked-out submodules remain unchanged.

## Packaged libraries

This table names the principal direct dependencies. `app/build.gradle.kts` is the version authority.

| Component | Version in source | License or notice source |
|---|---:|---|
| AndroidX and Jetpack Compose | Gradle-managed | Apache-2.0 |
| Kotlin and kotlinx libraries | Gradle-managed | Apache-2.0 |
| Termux terminal-view | 0.118.3 | Apache-2.0 |
| Sora Editor and TextMate module | 0.24.6 | LGPL-2.1-or-later in the bundled Sora grammar/catalog records; verify artifact terms for release |
| Sora `oniguruma-native` native Oniguruma binding | 0.24.6 | The locally resolved POM declares LGPL-2.1; the cached AAR contains no embedded license text, so native-engine notices require release-audit verification |
| Ktor and OkHttp | Gradle-managed | Apache-2.0 |
| MCP Kotlin SDK client and server | 0.17.0 | Apache-2.0, with earlier contributions identified under MIT by the upstream project |
| JetBrains Markdown | 0.7.17 | Apache-2.0 |
| Apache Commons Compress | 1.27.1 | Apache-2.0 |
| XZ for Java | 1.10 | 0BSD |
| colorpicker-compose | 1.3.0 | Apache-2.0 |
| Shizuku API and provider | 13.1.5 | MIT, as declared by the locally resolved module POMs |
| AndroidSVG | 1.4 | Apache-2.0 |
| `sherpa-onnx` Android AAR (with bundled ONNX Runtime 1.28) | 2.0.2 | Apache-2.0 (ONNX Runtime: MIT) |
| `desugar_jdk_libs` | 2.1.5 | GPL-2.0-only with the Classpath Exception, as declared by the locally resolved POM |

The Android package configuration excludes dependency `META-INF/LICENSE*` and `META-INF/NOTICE*` resources to avoid merge conflicts. A release audit must therefore confirm that required notices and license texts are supplied through appropriate bundled or accompanying materials.

## Voice models

Silero VAD v6.2 ships in the APK. The others are downloaded only when the user asks for them, each checked against a SHA-256 in `LocalVoiceCatalogData.kt` or `TinyAsrModels.kt`, and are used under their own terms.

| Model | Source | License |
|---|---|---|
| Silero VAD v6.2 (bundled) | `app/src/main/assets/voice/silero_vad_v6.2.onnx`; <https://github.com/snakers4/silero-vad> | `app/src/main/resources/licenses/MIT-Silero-VAD.txt` (MIT) |
| Pipecat Smart Turn v3.2 | <https://huggingface.co/pipecat-ai/smart-turn-v3> | BSD-2-Clause |
| TinyASR language models | <https://huggingface.co/TelegramMessenger/TinyASR>, at the revision in `TinyAsrModels.kt` | Apache-2.0 |
| SenseVoice Small INT8 | `sherpa-onnx` model releases | FunASR Model License 1.1 |
| Parakeet Unified EN 0.6B INT8 | `sherpa-onnx` model releases | NVIDIA Open Model License |
| Parakeet TDT 0.6B v3 INT8 | `sherpa-onnx` model releases | CC-BY-4.0 |
| Qwen3-ASR 0.6B INT8 | `sherpa-onnx` model releases | Apache-2.0 |
| Kokoro-82M EN and Multi INT8 | `sherpa-onnx` model releases | Apache-2.0 |
| Piper LJSpeech EN INT8 | `sherpa-onnx` model releases | Public domain (LJ Speech) |

## Fonts, grammars, icons, and palettes

| Asset | Provenance and license record |
|---|---|
| IBM Plex Mono | `app/src/main/resources/licenses/OFL-IBM-Plex-Mono.txt` (OFL-1.1) |
| Chakra Petch | `app/src/main/resources/licenses/OFL-Chakra-Petch.txt` (OFL-1.1) |
| KaTeX fonts | `app/src/main/resources/licenses/OFL-KaTeX.txt` (OFL-1.1) |
| 357 TextMate language and format definitions | Machine-readable source, commit, path, and license fields in `app/src/main/assets/textmate/catalog.json`; human-readable catalog in [`docs/editor-grammar-provenance.md`](docs/editor-grammar-provenance.md); imported by `tools/import-grammars.py` |
| Material Icon Theme file and folder icons | `app/src/main/assets/file-icons/`; imported by `tools/import-file-icons.py`; `app/src/main/resources/licenses/MIT-Material-Icon-Theme.txt` |
| AI provider, model-family, and speech-provider brand icons | `app/src/main/assets/ai-icons/`; imported by `tools/import-ai-icons.py` from `@lobehub/icons-static-svg` (MIT) and `simple-icons` (CC0-1.0); `app/src/main/resources/licenses/MIT-Lobe-Icons.txt` and `app/src/main/resources/licenses/CC0-Simple-Icons.txt` |
| Theme palettes | `app/src/main/java/dev/icode/mobile/designsystem/palettes/`; provenance and notices in `app/src/main/resources/licenses/MIT-Theme-Palettes.txt` |

The grammar catalog includes multiple licenses, including MIT, Apache-2.0, BSD variants, ISC, MPL-2.0, LGPL, GPL-3.0, Unlicense, and the TextMate Bundle License. Consult each catalog entry rather than applying one license to the whole grammar set.

## Downloaded at runtime

The Ubuntu base image and optional runtime tools are not bundled in the APK. When requested, they are downloaded from the exact sources recorded in the bundled runtime manifest, whose role and integrity boundary are documented in [Runtime and terminal](docs/runtime-and-terminal.md#exact-role-of-the-runtime-manifest). Current categories include:

- Ubuntu base and packages obtained through Ubuntu repositories;
- Android command-line tools, Platform, Build Tools, and related Google packages;
- ARM64 Android host tools;
- CMake and Ninja;
- optional Android NDK toolchains;
- Node.js; and
- uv/uvx.

These components retain their own upstream terms. The Android SDK license shown before SDK installation is stored at `app/src/main/assets/runtime/licences/android-sdk-license.txt`. The runtime manifest is provenance and integrity metadata, not a substitute for each downloaded component's license.

## Bundled license resources

Additional license texts and attribution records currently shipped in the source tree are under `app/src/main/resources/licenses/`. Submodules and vendored directories may also contain their own authoritative license files. Review both locations, the Gradle dependency graph, generated assets, native outputs, and the runtime manifest for every release.
