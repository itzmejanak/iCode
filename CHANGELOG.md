# Changelog

Notable user-visible changes to iCode are recorded here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and version numbers follow [Semantic Versioning](https://semver.org/).

[Unreleased]: https://github.com/itzmejanak/iCode/compare/v1.5.1...HEAD
[1.5.1]: https://github.com/itzmejanak/iCode/compare/v1.5.0...v1.5.1
[1.5.0]: https://github.com/itzmejanak/iCode/compare/v1.4.1...v1.5.0
[1.4.1]: https://github.com/itzmejanak/iCode/compare/v1.4.0...v1.4.1
[1.4.0]: https://github.com/itzmejanak/iCode/compare/v1.3.0...v1.4.0
[1.3.0]: https://github.com/itzmejanak/iCode/compare/v1.2.1...v1.3.0
[1.2.1]: https://github.com/itzmejanak/iCode/compare/v1.2.0...v1.2.1
[1.2.0]: https://github.com/itzmejanak/iCode/compare/v1.1.0...v1.2.0
[1.1.0]: https://github.com/itzmejanak/iCode/compare/v1.0.0...v1.1.0
[1.0.0]: https://github.com/itzmejanak/iCode/compare/v0.9.0...v1.0.0
[0.9.0]: https://github.com/itzmejanak/iCode/compare/v0.8.0...v0.9.0
[0.8.0]: https://github.com/itzmejanak/iCode/compare/v0.7.1...v0.8.0
[0.7.1]: https://github.com/itzmejanak/iCode/compare/v0.7.0...v0.7.1
[0.7.0]: https://github.com/itzmejanak/iCode/compare/v0.6.0...v0.7.0
[0.6.0]: https://github.com/itzmejanak/iCode/compare/v0.5.0...v0.6.0
[0.5.0]: https://github.com/itzmejanak/iCode/compare/v0.4.0...v0.5.0
[0.4.0]: https://github.com/itzmejanak/iCode/compare/v0.3.0...v0.4.0
[0.3.0]: https://github.com/itzmejanak/iCode/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/itzmejanak/iCode/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/itzmejanak/iCode/releases/tag/v0.1.0

## [Unreleased]

### Added

- Remove a voice model you do not use, and see how much room it frees.
- Every voice can be heard before you choose it, and has a name instead of a code.
- "Try it" on the Voice page: say something, iCode shows what it heard and says it back.
- The first start also asks who speaks.
- Undo after you delete a workspace, a file or a folder: on Home and in Files for 10 seconds, and in its notification as long as Trash has it.
- One line at the foot of Home and Files says what is new: a question, what failed, files that were not saved, what runs, an update. × puts it away.
- A workspace under Recent says what goes on there: the assistant works or asks, Git runs, files are not saved, a server runs.
- A clone, a pull or an install that failed has Retry and Put Away in Downloads.
- From this phone: folders and packed files of the phone become workspaces, several at once. iCode says at the end how much came, and by name what stayed out.
- Copy, move, pack or unpack to another place: pick it up, go there, Place Here. The bar says what happens in the folder you see, or why it cannot go there.
- Duplicate, Rename several and Details in one sheet, the same on Home and in Files.
- A clone asks for the account when the server wants one, and goes on with the same clone. It can go into a folder of a workspace, and takes an address in any form, `owner/name` too.
- The assistant deletes to Trash, lists what is there and brings it back. Deleting for good stays yours.
- A file edit shows its red and green lines in the step's sheet and in Phone Control, with the old and new line numbers when they are known. It works for iCode's edit and write tools and for coding agents' edits, including multi-file patches and Codex file changes, and stays in the saved chat. Edits known only from the old and new text show no line numbers. Large diffs are shortened to fit a phone screen.
- Workspace Layout in workspace settings and the Explorer/Editor menu: choose where the tools stand (left, right or bottom), whether tools stay beside code, roomy or compact rows, badges, Open Editors and the status bar, for all workspaces or one.
- Go to a line (`:12` or tapping `Ln` in the editor's status bar), go to a symbol (`@` in quick search), and jump back through the last 50 places you visited with ←.
- Ask the Assistant directly from a selected word or a line's problem, and run line-level Quick Fix when the language server offers one.
- Switch in workspace Search to include files Git ignores, kept with the workspace.

### Changed

- Voice is one page with your choices: your language, who listens, who speaks, the voice and its speed. A choice counts at once. There is no list of providers to set up first, and no Save.
- Voice has one language, for whoever listens or speaks. Until now each speech provider had its own. You find it by its name; the list shows what each takes on your phone.
- The assistant can change that language when you ask for it.
- Several voice models can be asked for: one downloads, the others wait their turn. Until now a second one stopped the first.
- Until a voice you chose is downloaded, the phone's own voice reads. Until now nothing was read.
- With larger text, the second line of a row or a bar goes on in another line. Until now it was cut.
- A cloud service for voice has one page with its account, and one button that adds it and uses it. A key it refuses is said at the field, not on another tab.
- When voice fails, a button helps: Fix opens the right place, Again tries once more. It is there in the chat, in the floating assistant and in live voice. Until now there was a path to read.
- When you remove the service that listened, this phone listens again if it can. Until now it was always Android.
- Every page has the same head: the way back, the title and the icons stand on the same lines. Search fields and short choices look the same everywhere too.
- What an install, a clone or a Git command prints opens in one terminal sheet, with Copy.
- An open file's tab shows the file's icon, and a dot while it is not saved.
- Files and Git have new icons, the ones you know from VS Code.
- A new version no longer opens a card over your page. It stands in the line on Home, in Settings and in About.
- What iCode installs, downloads, clones or copies has the same words in Downloads, in the phone's notifications and on Home. Stop is the word everywhere.
- Home starts with what you do first: a new workspace, a clone, a folder from the phone. Its bar with Linux, Terminal, Assistant, Downloads and the bell is at the bottom.
- A new workspace needs a name only, and opens.
- Files has four places at the bottom: Workspaces, This phone, Recent and Trash. The way to the folder stands under its name, and your pinned folders above the list.
- Notifications are in two groups, New and Earlier, and say where each comes from.
- What cannot be done with a file or a workspace now is grey and says why, before you tap it.
- A clone that is done opens nothing by itself. The line on Home and in Files has Open.
- Several packed files are unpacked as one job. A locked one is asked about first, and a wrong password is asked for again.
- A workspace is packed into the phone's Download folder unless you choose another place.
- Explorer, Editor and Search share the workspace frame, left/right/bottom tools rail and bottom status bar with Linux, branch, pull/push, problems and notifications.
- Explorer keeps expanded folders per workspace, compacts single-child folder chains into one row, greys Git-ignored files, supports inline creating and renaming with live checks, shows Open Editors and uses the shared item sheet, multi-select bar and Carry flow.
- Quick file search and `>` commands open inline in the top line instead of separate Quick Open and Command Palette pages; the floating workspace pill is hidden on Explorer, Editor and Search.
- Editor puts document tabs in the top line, Save in the bottom-right corner, inline Find & Replace, inline Problems panel, unified two-text recovery sheet and a pinned Save key beside the typing keys row; single Definition/References results open directly.
- Workspace Search keeps your query, options, folded files and scroll position while the workspace stays open.
- Workspace Search is case-insensitive by default; tap Aa to match case.

### Fixed

- Live voice with OpenAI says what is wrong in words. Until now a refused key was "HTTP 401".
- Deepgram hears your phone's language when you chose none. Until now it heard English. A language its model does not know is said as that.
- In a language no recognizer on the phone knows, Android listens and the page says why. Until now listening failed.
- A Deepgram voice of one language no longer reads another: one that speaks your language takes its place.
- The language you chose for voice stays when you download the phone's own recognizer from the microphone's question. Until now it went back to the phone's.
- Phone Control turns on again with Shizuku after Android has marked its service as crashed (#104, thanks to mdtawhidislamtg).
- The assistant's reasoning shows its formatting, such as bold text and lists, not the raw marks (#105, thanks to mdtawhidislamtg).
- In a new chat with a coding agent, your first message is on the page from the start. Until now it showed only later.
- A clone in Downloads keeps its name when you type another one into the form.
- An update whose download stopped can be tried again at once.
- A clone, a pull or a push that did not work says why in a few words: no internet, it needs an account, no such repository. Tried again, it is one notification, not several.
- A workspace that came back from Trash no longer shows a raw path in Notifications.
- A voice model that waits its turn says so in Downloads. Until now it looked as if it was coming.
- The floating handle stays at the bottom of the Files page in a workspace. Until now it could stand at the top, beside +.
- Editor key row no longer expands over the code and tab strip while the soft keyboard is open.

## [1.5.1] - 2026-12-31

### Fixed

- Linux installs on Android 11 and 12. Until now the setup always ended there with "The runtime did not answer a health check" (#100, #101, #103).
- Where Linux does not start, the message says why.
- An answer, an install or a clone goes on with the screen off. Until now the phone could fall asleep in the middle of it (#96).
- Installing a coding agent tries again when the connection drops for a moment, and LarpCode's download goes on by itself where it was cut off (#99).
- A photo or file picked for a message can still be sent after iCode was closed in between (#102).
- Web search works in LarpCode and OpenCode. The first search waited one minute for a second yes, and failed without it (#98).
- A coding agent that needs a phone folder now asks for All Files Access. Until now the folder just looked empty (#97).
- "Not now" to a permission holds for the rest of the answer.

## [1.5.0] - 2026-12-31

### Added

- The assistant has a face: a blue pear with your accent color, in place of the floating bubble, live voice's orb and the sparkle icon. It shows what goes on: it listens, thinks, types, works on the phone, waits, asks, is done, or could not finish.
- The pear is there inside iCode too, without Phone Control. In the chat a tap on it stops reading aloud, or leads to the open question, the running step or the newest message. Settings › Assistant › Floating Assistant turns it off everywhere. A bubble you had hidden stays hidden.
- A guided first start: four short pages, then Linux, its tools, the assistant and the voice come by themselves. You can leave it at any time: a bar on Home shows how far it is, and it goes on after a restart. An update changes none of your choices.
- A new setup starts with LarpCode: free to start, no account. Another coding agent or your own model is one tap away, and an agent that needs an account asks you to sign in once it is here.
- During the setup a tap on a part shows what its installer says, and **Choose** lists more tools to add, such as the Android SDK or Node.js.
- Where no assistant is set up, the chat, the floating assistant and the commit message button offer it on the spot.
- Listening on this phone in 73 languages with TinyASR: small, offline, and quick. It is offered at the first tap on the microphone. A voice you already use stays.
- Live voice answers questions: say "yes" or "no", in English or Hindi, or tap. Anything else you say takes the question's place and is sent at once. Removing an app and its like still need a tap.
- Phone Control can be turned on where it is needed: from the floating chat, and when a job needs the screen, which then goes on. With Shizuku it takes one tap. This works with every assistant and coding agent.
- While a commit message is being written, the same button stops it. What you had typed stays.

### Changed

- Live voice over apps has one bubble: your words, then the step, the question or the answer. Mute and End stay in reach while the assistant works on the phone, and a question has two buttons in place of the large card.
- When a task is done in live voice, the floating chat no longer opens by itself. A tap on the pear opens it.
- Live voice made small, a merge in progress and a missing microphone permission stand on a bar above the bottom bar. They no longer cover it or move the page.
- Menus, questions, hints and empty pages say it in fewer words. The access menu says once what an agent may always do.
- A step you stopped is grey, no longer red like a failed one. "Stopped before it ran" is said only of a step that never began.
- The first button of Home's bottom bar shows the iCode mark, and the Linux runtime has the same icon everywhere.
- LarpCode says "Free to start" in place of "Unlimited": its free models have a limit.

### Fixed

- A video or music no longer gets in the way of live voice: it plays on as loud as before, and is quiet only while you or the assistant talk. Before, live voice paused it, and what you said over it was not understood.
- Live voice is muted during a phone call and listens again after it, says so when it did not catch a word, and no longer misses the start of a sentence with offline listening.
- A job on the phone starts at once. "Open the Clock, then press Home" took 12.7 seconds and takes 2.2. After the Home key the assistant sees the home screen, no longer the app that was just leaving.
- A phone job stopped from the notification no longer says "Done", and one that failed in another chat no longer looks finished: a tap opens that chat.
- The floating assistant stays on the screen when the phone is turned, and keeps off Android's three buttons. Dragging it from a side edge is no longer taken for Back, and its words no longer take touches meant for the app under them.
- Nothing starts without your word: the Git icon beside a workspace's files no longer creates a repository, and opening the Linux page no longer starts its download. Aborting a merge or rebase, removing the saved Git token and clearing Phone Control's activity log ask first.
- Coding agents can be installed while Linux still installs its first tools. All of them failed there before, Retry too, until iCode started again.
- A failed install says why in a few words, such as "No internet", and a LarpCode download that was cut off goes on where it stopped.
- Adding a model provider opens the form of the one you chose. It could open as OpenAI, without a field for the server's address. An MCP server's page knows its server at once too.
- Without internet the chat says "No internet · Reconnecting…" until it is back, and a turn that gives up names that as the reason.
- The message field shows the model's name in full, also right after iCode starts. It was cut to "GPT-6…", or was a raw id until the agent had answered.
- A tool call with wrong field names is refused with the right ones before you are asked about it.
- Your accent color can be read as text and icons on the light theme, where every color offered was too pale. Filled buttons keep the exact color.
- The suggestions over the floating chat are solid: the page behind them no longer shows through their words.
- The splash screen lets iCode's icon finish changing before the app opens. In release builds it was cut off about halfway.

## [1.4.1] - 2026-12-30

### Changed

- A chat is kept whole. Until now the oldest messages were deleted past 400 (#95).
- Share gives the whole chat; a long one goes as a file. Until now it was cut at its end (#95).
- Settings › Source Control › Commit Message Model opens the same list as the chat, with its search and the coding agents. An agent writes the message in a session of its own, which is deleted afterwards; some versions of Antigravity can only close it.
- "Same as chat" for commit messages now follows the chat: when a coding agent answers there, it writes the commit messages too. A cheaper model can be chosen in the same list.

### Fixed

- Text the assistant types goes over what is selected in a field, as when a person types, instead of beside it (#94).
- A chat goes on with any coding agent. A copied chat, another agent, and one you come back to are told what was said without them (#95).
- When a coding agent has lost its own session, the chat goes on in a new one and a notice says so. Until now OpenCode, LarpCode and Codex stopped with an error each time, and the others forgot the chat without a word (#95).
- Antigravity's last words are no longer lost when they arrive just after it says that it is finished.
- In the floating panel, the warning about pictures names the model that will answer, and Send is sent to the coding agent in use whatever the built-in assistant's model can read (#95).
- The model lists ask for the coding agents again after their service failed to start, instead of leaving them out until iCode is restarted.

## [1.4.0] - 2026-12-30

### Added

- The assistant sees the fields, choices and buttons further down a page, and brings each into view when it needs it, so a long form takes fewer steps (#92).
- With phone control on, the assistant can read the clipboard while another app is in front. It asks first, as before.

### Changed

- In a live conversation, noise no longer touches the assistant's work. A sound pauses the voice at most, and only words such as "stop" end the work.
- The Voice settings are redesigned: Save is in the bottom bar when something changed, a problem is shown under its own field, and a voice model has its own download card.
- The assistant sets up models, speech, MCP servers, language servers, runtime tools and rules through one tool instead of 18, which makes the tool descriptions sent with each request about a quarter shorter. Every change is still asked about.
- After a phone action fails, the assistant no longer carries out the ones that were to follow it, and gets the current screen with the refusal instead of having to ask for it (#92, #93).
- Long phone tasks send Claude, OpenAI, Google and DeepSeek mostly what is new at each step. With Claude, the instructions and tools are also kept between steps.
- Claude models picked from the provider's own list now come with their real limits, pictures and efforts.

### Fixed

- Text and taps on the phone reach the control that was named, or nothing at all (#92).
- A tap is called done only when the phone shows that it was (#93).
- A phone action is no longer refused because the screen changed while its control is still there (#93).
- Pages in Chrome that have finished loading are no longer waited for, which makes phone tasks on web pages much faster.
- A batch of phone steps that stopped early is no longer reported as done.
- Opening a link on the phone can no longer skip its question.
- A message queued for a coding agent in another chat is sent when the agent is free, instead of waiting forever.
- A coding agent's open chat gets the right tools after a switch from Plan to Code.
- Undoing a clipboard change no longer brings back an older text.
- Choosing an effort no longer fails on Claude 4.7 and newer.

## [1.3.0] - 2026-12-29

### Added

- Added accuracy-first on-device speech recognition with automatic language routing across Parakeet, SenseVoice, and Qwen3-ASR, backed by resumable, SHA-256-verified model downloads (#80).
- Added offline streaming speech with Kokoro and Piper, full-duplex voice input, and a redesigned Voice settings flow for provider, model, and microphone testing (#80).

### Fixed

- Kept installed speech-recognition models available when switching languages, surfaced local TTS synthesis failures after partial playback, and removed voice choices unsupported by single-speaker Piper (#80).

## [1.2.1] - 2026-12-28

### Fixed

- Fixed an immediate startup crash (`NoSuchMethodException: androidx.work.impl.WorkDatabase_Impl.<init>`) in R8-minified release builds introduced by AGP 9.5.3 full-mode shrinking by explicitly keeping reflective constructors for `RoomDatabase`, WorkManager `ListenableWorker`/`InputMerger` implementations, and Ktor `HttpClientEngineContainer` providers.

## [1.2.0] - 2026-12-28

### Added

- Direct **Ktor-native Assistant Engine** replacing Koog with native streaming protocol adapters for OpenAI (Chat & Responses), Anthropic, Google Gemini, Ollama, OpenRouter, and OpenAI-compatible endpoints (#79).
- First-class **DeepSeek** provider support across model catalogue, streaming reasoning, and native tool calling (#79).

### Changed

- Upgraded build toolchain and core dependencies to **Gradle 9.9.4**, **AGP 9.5.3**, **compileSdk 37.1**, **Ktor 3.6.3**, **MCP SDK 0.17.0**, **Compose BOM 2026.12.00**, and **ColorPicker 1.3.0**.
- Hardened phone-control execution serialization, snapshot/window addressing, adaptive bounds verification, read-only duplicate app probing, live policy routing, URI/password audit redaction, and explicit screenshot capture error reporting (#90).

### Fixed

- Fixed system **Back** navigation stopping inside iCode after hands-off coding-agent phone-control turns by gating overlay focus/Back dispatch on active surfaces, rendering coding-agent pending-action cards cleanly on the floating Asking surface, and detaching overlays immediately on TurnOff (#89).
- Fixed phone-control text input, IME, and clipboard edge cases including append-mode double-typing guards, IME package/session scoping, terminal triple-type elimination, multiline newline preservation, clipboard 100k size caps, and safe undo retention (#90).

## [1.1.0] - 2026-12-28

### Added

- Unified **Phone Control Architecture** with capability matrix, deterministic Internal/UI/Cooperative router, shared policy tiers (`Free` / `Notify` / `Confirm` / `Never`), redacted audit trail, versioned foreground/snapshot observer, and context-aware scroll capture across native Assistant and all six coding agents (#81, #82, #83).
- General **Android Package Catalog** (without `QUERY_ALL_PACKAGES`), unified **Typed Intent & App Launcher** with ambiguity and foreground verification, and redacted **Typed Clipboard** operations with foreground honesty and safe undo (#84, #85, #86).
- Device-level **P1/P2 Phone Capabilities**: device state & settings (`phone_settings`), authorized active notifications (`phone_notifications`), scoped MediaStore & SAF documents (`phone_media`), and legitimate package management (`phone_package_ops`).
- Dedicated **Control Policy** page (`Settings › Assistant › Phone Control › Control Policy`) with `Strict` / `Balanced` / `Autonomous` presets, compact tap-to-cycle tier rows with inline 4-way expand, and `Policy` / `Activity` on iCode's bottom bar.
- **Real-time Update & Website Checks** with immediate startup/resume checks, 2-minute foreground live ticks, offline-to-online reconnect catch-up, conditional `ETag / 304` requests, 15-minute background WorkManager release/notice alerts (`App updates` channel), and a clean app-wide centered update modal.

### Changed

- Unified the floating chat menu's **Switch Model** view 1:1 with the in-app searchable model index, sharing `AnswererModelIndex` with live search, filter rail, square-rounded badges, and auth notices.
- Added debounced foreground status refresh and `Update` status labels for coding agents.

### Fixed

- Eliminated false `SCREEN_CHANGED` rejections on fresh snapshots, `phone_fill` field-1 aborts, and stale transition activity reads during app launches.
- Fixed Chrome and launchable system-app ranking in the package catalog and inline settled screen reporting for external MCP coding-agent turns.
- Fixed NDK (Side by side) 27.0.12077973 and 28.2.13676358 checksum mismatch errors by refreshing their pinned archive hashes/sizes, requesting identity encoding on binary downloads, and reading live runtime manifest overrides without requiring an app restart (#88).

## [1.0.0] - 2026-12-28

### Added

- Native **Coding Agents** architecture powered by a bundled Go `agentd` supervisor and persistent PRoot host, supporting **OpenCode**, **Claude Code**, **Codex**, **DeepSeek Harness**, **Antigravity (ACP)**, and **LarpCode** (isolated install, WARP/MASQUE network settings, and auto-retry on IP rotation).
- Unified **iCode MCP Superpower Bridge** exposing iCode tools (workspace, language services, terminals, phone control, providers, and voice) directly to coding agents.
- Dynamic **slash command discovery and execution** across coding agents, plus workspace-aware command catalogs.
- One shared **iCode Permission Policy** enforced consistently across all coding agents and iCode MCP hops (#87).
- Per-harness **context budget and compaction meter** with a detailed usage/threshold popover and strict cross-agent session isolation.
- Decoupled live streaming and a windowed chat feed for responsive long sessions.

### Changed

- Refined the assistant composer and coding-agent surfaces: moved the workspace folder action before the mode chip, tightened model/thinking/mode controls, moved **Rewind Workspace** into the overflow menu, surfaced active-agent permission boundaries, and removed cluttered status tags across agent pages.
- Hardened cross-harness tool step execution with grouped parallel tool calls, canonical tool aliases, on-demand full step output loading, and distinct `Stopped` vs. `Failed` status labels.

### Fixed

- Fixed ElevenLabs text-to-speech and voice listing failing when using restricted API keys that lack `models_read` permission (#78).
- Fixed Codex installation to resolve official releases directly without brittle install scripts and report determinate download progress.
- Fixed fresh-install LarpCode WARP toggle failures under Android PRoot by stripping upstream gzip corruption and proactively wrapping `usque` DNS resolution.

## [0.9.0] - 2026-12-25

### Added

- Shared Assistant **Rules** (`Settings › Assistant › Rules`) and **Smart Batching** (`Settings › Assistant › Phone Control`), backed by one policy capability readable and updatable from both Settings and the assistant — covering custom instructions, locked security hand-overs, optional pause boundaries, and configurable check-in pace (#69, #70, #71).
- App-level update availability surfaces with a unified top-bar Upgrade Ring icon across all states, a non-blocking update sheet, a Workspace rail indicator, and a Settings badge (#76).
- On-demand Android permission requests from any surface — including microphone, storage, and install prompts from the floating panel and background agent turns — with automatic App Info fallback and seamless resume (#73).
- Persistent silent pinch-to-zoom across the code editor, terminal, assistant chats, diffs, Markdown previews, and the floating panel (#74).
- Horizontal workspace and Home chip rail inside floating Chats so switching chat places stays one tap away (#72).

### Fixed

- Fixed the floating error state's recovery button to foreground the target app being operated (or open the chat in iCode when no external app is involved) and reliably launch activities before dismissing the overlay (#75).

## [0.8.0] - 2026-12-19

### Added

- Real-time Live Voice conversation mode with continuous hands-free listening, hardware echo cancellation, mid-sentence barge-in, and both OpenAI Realtime and universal streaming pipeline support (#67).
- Full-screen Gemini Horizon live voice stage in Assistant and a box-free floating Living Light Orb with frosted Mute/End satellites, audio-aligned listening motion, and unlimited auto-scrolling captions over other apps.
- Equal-client backend capability parity across UI and assistant tools, adding provider Test Connection, Use in Chat, model discovery, spoken-reply controls, and shared command execution (#62).

### Fixed

- Enforced strict mutual exclusion between speech playback and microphone listening so the assistant never hears its own spoken replies (#68).
- Isolated live voice hearings from the chat composers so spoken live prompts never leak into the floating input box or send twice after closing live mode.

## [0.7.1] - 2026-12-17

### Added

- Pasting images and files into the terminal — from Gboard's clipboard strip, iCode's Paste key, long-press Paste, or automated paste — now stages them into `/tmp/icode-paste/` inside the Linux runtime and inserts their path so vision TUIs like `opencode` and shell tools can read them directly (#57).

### Fixed

- Fixed "Turn On With Shizuku" and Shizuku input/screenshot fallbacks failing on Android 14 OEM ROMs where Shizuku's user service crashes on startup by falling back directly to Shizuku's server process execution (#61).
- Fixed phone control returning an empty screen inside iCode itself by excluding only iCode's floating overlays and approval prompts while keeping Explorer, Editor, Terminal, and Settings operable (#59).
- Fixed accessibility IME typing flakiness — doubled text, dropped first characters, and false refusals — with static Android 13+ IME binding, main-thread session tracking, focus-bounce settling, and ordered input clearing (#58).
- Suppressed the system soft keyboard during hands-off phone control and automated typing, restoring automatic keyboard display as soon as the assistant pauses, finishes, or the floating panel opens (#60).

## [0.7.0] - 2026-12-16

### Added

- Faster, adaptive phone execution with multi-field form filling (`phone_fill`), surprise-guarded action sequences (`phone_actions`) that stop immediately on unexpected modals or dialogs, precision and multi-step scrolling (`small`/`medium`/`large` reach and repeat count), directional element swipes, and inline turn completion.
- Zero-turn floating start that attaches the live underlying screen on the first turn, paired with compact per-action screen deltas (`Delta: ...`) and sliding-window prompt compaction to cut stale screen tokens in long sessions.

### Changed

- Upgraded the phone-control engine for faster, cleaner operation: filtered background status-bar noise, reactive profile-driven settling without double-waits, keyboard-free verified typing before IME fallback, non-blocking cursor motion, hit-tested bubble touch passthrough, cached app lookups, coalesced background chat persistence, and capability-aware tools and prompts for text-only vs. vision models.
- Reduced redundant mid-task approval prompts by letting an approved browser cover web links and any approved app cover Android navigation keys, while keeping per-app boundaries and sensitive-screen safety refusals intact.

### Fixed

- Fixed reading live output from canvas terminal emulators (including iCode's built-in terminal, Termux, and opaque third-party terminals with automatic high-detail visual fallback) (#55).
- Fixed web portal dropdowns, active popup windows, and dialog layering in browsers and native apps, with automatic visual capture when an expanded dropdown hides its options (#56).
- Fixed false no-op reports caused by status-bar tickers, button focus rings, or slow OEM wheel/spring animations by adding a bounded late-animation re-check.

## [0.6.0] - 2026-12-16

### Added

- Full floating chat menus and navigation: long-press actions on messages and answers (Copy, Edit with attachment restoration and take-back, Retry, Select text, Read aloud, Delete), tappable step runs and detail views that open files, diffs, or live terminals, searchable Chats with relative timestamps, inline rename, share, duplicate, and delete, and swipeable clarification questions with Back and Skip.

### Fixed

- Fixed `phone_type` failing to enter commands in terminal emulator apps such as Termux and MT Manager by detecting terminal views, validating the active accessibility input connection against the target app, waking untapped terminals, and preserving shell prompts without `Ctrl+A` corruption (#53).
- Fixed the floating assistant's transient Done banner clipping its Chat action on narrow screens and covering host app bottom controls by anchoring it cleanly at the top with two-line wrapping and swipe/tap dismiss, alongside a top/bottom dock toggle for the Asking card and responsive working-step pill sizing (#54).
- Improved floating chat long-press vs. scroll gesture handling so context menus open reliably without fighting text selection or list scrolling.

## [0.5.0] - 2026-12-15

### Changed

- Unified the separate in-app floating pills (tool menu, notifications, and undo/redo) into one compact floating hub with smoother docking, active tool card border indicators, and a direct Trash shortcut, while removing file undo/redo.

### Fixed

- Fixed Linux runtime DNS resolution on networks where `8.8.8.8`/`8.8.4.4` are unreachable (#52): guest DNS now routes through Android's active resolver (supporting Wi-Fi, mobile data, VPNs, Private DNS, and link-local IPv6 routers seamlessly) and automatically migrates existing installs while preserving custom `/etc/resolv.conf` edits.

## [0.4.0] - 2026-12-13

### Added

- Real-time assistant cursor while operating the phone, with live touch cues and navigation icons inside the floating bubble.
- Unified Downloads screen with liquid-fill progress cards and live terminal links for runtime, tool, and app update downloads.
- Richer phone-control interactions for browsers and apps, including double-tap, drag, slider control, pinch zoom, wait, editor/browser keys, and numbered Set-of-Mark screenshots for visual recovery.

### Changed

- Redesigned onboarding, runtime installation, and tool setup screens with environment-aware icon transitions and cleaner step-by-step progress.
- Upgraded browser and screen reading to preserve webpage text, JS-driven controls, ARIA roles, popups, and clipped nested scrollers, paired with Android 13+ IME typing for Unicode and `contenteditable` fields.

### Fixed

- Floating chat now opens directly at the latest message for long current and previous sessions, eliminating scroll-through jank and overlay crashes, with lazy chat history loading.
- Fixed crashes during background activity and multi-file Git diff browsing, editor cursor and syntax lifecycle leaks, Markdown image/math edge cases, and floating bubble touch interference on Android 14+.
- Applied the same sensitive-screen safety refusals to coordinate phone actions as element actions.

## [0.3.0] - 2026-12-05

### Added

- Floating assistant bottom sheet over any app with a clean header, quick suggestions, voice listening, hands-free Talk mode, and inline Add, Model, and Chats views (including switching between Home and workspace chats).
- Live sound-reactive glowing wave animation above the floating listening bar driven by real-time microphone audio levels across Android and cloud speech engines.
- Dedicated floating conversation and hands-off states: animated thinking shimmer, inline read-aloud waveform control with copy and retry actions, inline questions, collapsible human-readable tool summaries, failure recovery actions, beside-the-bubble working step pill, clearer approval cards, look-in pause banner, and compact Done notice.
- Bundled 71 contrast-aware AI provider, model-family, and speech-provider brand icons with accurate resolution across direct providers, OpenRouter, Ollama, and OpenAI-compatible servers — shown consistently in the floating panel, in-app assistant chat, provider and model pickers, commit message model settings, and voice settings.
- Built-in floating text-action toolbar (Paste, Cut, Copy, Select All, and system text actions) on long press inside the floating overlay window.

### Changed

- Replaced the bubble's old typing bar, voice pill, and detached overlay sheets with the unified full-width floating bottom sheet; opening the panel while the assistant works on the phone pauses its next step until you close it.
- Replaced two-letter text monograms and plain color dots in provider, model, and speech pickers with resolved brand icons that adapt to dark, light, and AMOLED themes.

### Fixed

- Fixed floating panel keyboard and status-bar inset handling so the composer stays above the keyboard, the sheet never overlaps the status bar, and background apps stay readable without OS blur.
- Fixed a crash when attaching a photo, file, or screen capture from the floating panel, and stopped stale microphone warnings from appearing while idle or typing.
- Fixed release build metadata extraction to read `minSdk` reliably from `aapt2` badging.

## [0.2.0] - 2026-11-16

### Added

- End-to-end language-server support with presets for common servers, diagnostics in the editor and Problems, completion, hover, signatures, definitions, references, symbols, code actions, formatting, rename, and assistant language tools.
- Stable, beta, preview, staging, and development environments with separate packages, data, and branding; stable, beta, and preview use separate update channels, chosen by release tag.
- Assistant questions, phone-storage access after asking, chats outside any workspace, editing sent messages, Continue at the step limit, and terminal-backed commands.
- Optional phone control with an assistant bubble, Android accessibility integration, Shizuku support, sensitive-screen handoff, and foreground controls.
- Configurable speech recognition and synthesis through Android services or supported remote providers.
- Local and remote MCP servers, tool approval controls, OAuth return handling, prompts/resources, encrypted secrets, and assistant integration.
- Runtime tool setup for Node.js and uv/uvx.
- Dark, light, and AMOLED theme variants, per-theme selection, phone-theme matching, and settings search for every variant.
- Workspace tool dock, badges, contextual suggestions, and movable edge controls for tools, notices, and undo/redo.

### Changed

- Replaced every dialog with a sheet that swipes closed.
- Replaced overlapping plans and implementation journals with a verified product contract, current architecture, focused subsystem guides, and one roadmap for unfinished work.
- Expanded syntax highlighting to 357 bundled TextMate language and format definitions, loaded on demand and shared by the editor, Markdown, chat, diffs, conflicts, search results, and assistant change views.
- Added bounded behavior and clear fallback messages for large files, long lines, and individual grammar failures.
- Redesigned the launcher, recent workspaces, file and folder icons, workspace navigation, runtime status, empty editor, search, About, and loading states.
- Kept home terminal/assistant sessions separate from workspace sessions and preserved each workspace tool's navigation and scroll state.
- Reworked notifications and background-work reporting with clearer locations, outcomes, actions, filtering, and finished-work alerts.
- Improved editor completion ranking and presentation, language-aware file detection, semantic highlighting, and loading/confirmation behavior.

### Fixed

- Prevented floating controls from resetting or drawing above sheets.
- Preserved terminal and chat scroll position and corrected duplicate navigation stacks and terminal-session context.
- Stopped Quick Open from matching the folders that hold workspaces and made long recent-file lists in the empty editor scroll.
- Distinguished TypeScript `.ts` files from MPEG transport streams and improved content-based media detection.
- Avoided repeated thumbnail decoding and unnecessary sorting in large storage views.
- Continued assistant retries from completed tool steps instead of running those steps or answered questions again.

## [0.1.0] - 2026-11-01

### Added

- Native Android workspace management for creating, importing, cloning, renaming, and deleting projects in app-private storage, with access through Android's Files app.
- A native editor with syntax highlighting, tabs, autosave and draft recovery, external-change handling, find and replace, Markdown preview, Quick Open, and workspace search.
- A checksum-verified Ubuntu ARM64 userspace under PRoot, a Termux-based terminal with sessions retained while iCode's process remains alive, background process controls, and installable Linux tools.
- Git status, diffs, staging, commits, branches, history, conflicts, fetch, pull, push, HTTPS/SSH authentication, and GPG signing.
- Language-service settings that save, start, and stop language-server processes.
- Android project Build and Run through the project's Gradle wrapper and Android's package installer.
- A bring-your-own-provider AI assistant with local per-workspace chat history, file and image attachments, retries, approval modes, workspace file tools, commands, and Git integration.
- Runtime, storage, editor, terminal, language, Git, appearance, and application settings with dark, light, and AMOLED themes.
- Android notifications for long-running runtime, terminal, Git, build, and assistant work.

### Security

- Keystore-backed encryption for supported stored credentials and provider secrets.
- Digest verification for pinned runtime and tool downloads and SHA-256 publication for release APKs.
