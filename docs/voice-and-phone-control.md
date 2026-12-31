# Voice and phone control

This document describes iCode's current voice and Android phone-control behavior. The [privacy policy](../PRIVACY.md) and [security policy](../SECURITY.md) are the policy sources for data handling and vulnerability reporting.

## Status labels

This page uses the four canonical labels defined in the documentation index: [Done, Partially Done, Not Started, and Needs Verification](README.md#status-labels). A **Done** provider cell below is limited to repository implementation and automated coverage; the separate acceptance column records the required real-provider and device evidence.

All real cloud-provider checks, real-device checks, and phone-control safety checks described below are **Needs Verification** unless a missing implementation keeps the broader capability **Partially Done** or **Not Started**.

## Voice capabilities

<p>
  <img src="https://raw.githubusercontent.com/itzmejanak/iCodeScreens/main/dark/settings/assistant/voice/own-voice.webp" alt="The Voice page" width="200">
  <img src="https://raw.githubusercontent.com/itzmejanak/iCodeScreens/main/dark/settings/assistant/voice/sheet-who-listens/default.webp" alt="Who listens" width="200">
  <img src="https://raw.githubusercontent.com/itzmejanak/iCodeScreens/main/dark/settings/assistant/voice/sheet-who-speaks/default.webp" alt="Who speaks" width="200">
  <img src="https://raw.githubusercontent.com/itzmejanak/iCodeScreens/main/dark/settings/assistant/voice/try-it/heard.webp" alt="Try it" width="200">
</p>

Listening and speaking are separate capabilities. One provider is selected for speech recognition and another can be selected for text-to-speech (TTS). Both selections default to Android. The provider list, encrypted key store, configuration owner, and assistant management tools are shared, but recognition and TTS use different engine interfaces.

| Provider | Listening implementation | Speaking implementation | Real provider/device status | Acceptance note |
|---|---|---|---|---|
| Android | **Done** | **Done** | **Needs Verification** | Check supported Android versions, installed recognizers, TTS engines, languages, and OEMs. |
| AssemblyAI | **Done** | **Done** | **Needs Verification** | Check a real account and device. |
| OpenAI | **Done** | **Done** | **Needs Verification** | Check a real account and device. |
| Your own server (OpenAI-compatible) | **Done** | **Done** | **Needs Verification** | Check each chosen compatible server. |
| Deepgram | **Done** | **Done** | **Needs Verification** | Check a real account and device. |
| Google Cloud | **Done** | **Done** | **Needs Verification** | Check a real account and device. |
| Azure AI Speech | **Not Started** | **Done** | **Needs Verification** | Listening has no adapter; check speaking with a real account and device. |
| ElevenLabs | **Not Started** | **Done** | **Needs Verification** | Listening has no adapter; check speaking with a real account and device. |

Azure and ElevenLabs cannot currently be selected for listening. Their implemented capability is speaking only.

**One language.** What the user speaks and is read to is one setting for all of voice (`VoiceState.language`), and no provider has its own. Nothing chosen means the phone's language. Whoever listens or speaks is told it (Deepgram would otherwise hear English), the first start and Voice settings set the same one, and the assistant's tool changes it for everyone at once. Up to 1.5.1 each provider had its own; the first start after the update keeps the one of who listens, else of who speaks (`SpeechProviderStore.oneLanguage`).

**One page.** Settings › Assistant › Voice asks what the first start asked, with the same rows and sheets (`ui/setup/VoiceRowParts.kt`, `VoiceSheets.kt`, `VoicesSheet.kt`, `LanguageSheet.kt`): the language, who listens, who speaks, and, where there is something to choose, the voice and its speed. A choice counts at once and downloads nothing; the row then shows the size and **Download**. How a row stands (ready, to get, coming, failed, its account needs the user, not in this language) and what a choice does is one rule, `VoiceRows`; the voices and their names are `SpeakerVoices` and `VoiceNames`. This phone is one provider; the several that 1.5.1 allowed become one at the first start after the update (`SpeechProviderStore.oneHere`).

**A cloud service's page** (`VoiceServiceScreen`) holds only its account: the key or the address, the region or servers, the models, and its name. It is reached from the sheets of who listens and who speaks, and **Add and Use** adds it and lets it do what the user came for. What is chosen there counts at once; only what is typed waits for **Save**. A refused key is said at its field. What the page says and allows is worked out in `ServiceAccount`, without a screen. When the service that listened is removed, this phone listens again where its recognizer is here, else Android (`VoiceState.listenerWithout`). A typed key stays in the page's memory and is never saved with its state.

<img src="https://raw.githubusercontent.com/itzmejanak/iCodeScreens/main/dark/settings/assistant/voice-service/new/default.webp" width="200" alt="A new cloud service: one field, and where the voice will go"> <img src="https://raw.githubusercontent.com/itzmejanak/iCodeScreens/main/dark/settings/assistant/voice-service/default.webp" width="200" alt="The service once it is added"> <img src="https://raw.githubusercontent.com/itzmejanak/iCodeScreens/main/dark/settings/assistant/voice-service/key/refused.webp" width="200" alt="A refused key, said at its field"> <img src="https://raw.githubusercontent.com/itzmejanak/iCodeScreens/main/dark/settings/assistant/voice-service/own-server.webp" width="200" alt="The user's own server">

**When voice fails** where it is used, one rule (`domain/voice/VoiceTrouble.kt`) says what is wrong in a few words and gives the one button that helps (`ui/VoiceHelp.kt`): **Fix** for an account that is wrong opens that service's page, Fix for a listener that cannot do it here opens Voice, **Open** brings iCode to the screen where Android asks for that before it gives the microphone, and **Again** is there for what passes by itself. It is the same in the chat (a bar on the message field), in the floating panel, and in live voice: small, as a page and in the panel. Fix ends a live conversation first. The bar goes once the trouble is put right, or when the user types. That no word came is only said, and a notice about an answer that was not read aloud opens Voice.

<img src="https://raw.githubusercontent.com/itzmejanak/iCodeScreens/main/dark/tools/assistant/chat/voice-fails/key-refused.webp" width="200" alt="In the chat: the key was refused, and Fix"> <img src="https://raw.githubusercontent.com/itzmejanak/iCodeScreens/main/dark/tools/assistant/floating-panel/voice-fails/key-refused.webp" width="200" alt="The same in the floating panel"> <img src="https://raw.githubusercontent.com/itzmejanak/iCodeScreens/main/dark/tools/assistant/live-voice/fails/key-refused.webp" width="200" alt="The same in live voice"> <img src="https://raw.githubusercontent.com/itzmejanak/iCodeScreens/main/dark/tools/assistant/chat/voice-fails/no-connection.webp" width="200" alt="No connection, and Again">

**Try it**, at the foot of the Voice page, shows what was heard and says it back. It asks for the microphone where that is missing, and waits while live voice is on. Until a chosen recognizer is downloaded, Android listens there, and the bar says so; the microphone in the chat asks first instead, so nobody's voice goes to Android unasked.

**Who stands in.** Provider failures do not silently fall back to another provider: iCode reports the failure, and leaves the other selection unchanged. Only this phone's own gives way (`VoiceState.serving`): to Android's recognizer for a language no recognizer here knows, and to the phone's voice until the chosen one is downloaded. The rows say both. A failure is kept with its kind (`SpeechTrouble`), so that a row knows whether the user can mend it.

## Speech recognition

**Status: Partially Done**

Recognition adapters exist for Android, AssemblyAI, OpenAI, OpenAI-compatible servers, Deepgram, and Google Cloud. Azure and ElevenLabs listening remain unimplemented, and all real-provider and device evidence remains outstanding.

`SpeechEngine` gives every recognizer the same request and event flow. `SpeechEngines.of` selects the adapter from the provider kind:

- Android uses `SpeechRecognizer`, including on-device recognition where Android makes it available.
- AssemblyAI, OpenAI, and Deepgram use streaming connections.
- OpenAI-compatible and Google Cloud recognition upload the completed audio.
- Azure and ElevenLabs listening are rejected because no listening adapter exists.

One process-scoped `VoiceCoordinator` owns listening for the chat composer and bubble. `SpeechHearings` permits one active hearing and stops the previous hearing before beginning another. Android's recognizer owns its own microphone path. Other providers share `SpeechMicrophone`, which opens Android `AudioRecord` only while its audio flow is collected.

Upload recognition can buffer raw PCM in memory for up to 120 seconds before sending it. Streaming adapters send frames as they arrive. iCode does not intentionally write raw microphone audio to disk.

## Text-to-speech

**Status: Needs Verification**

`VoiceEngine` is the speaking interface. `SpeechEngines.voiceOf` selects Android TTS or a provider adapter. Cloud adapters request PCM or WAV audio and share the playback path. Sentences can be sent while the model is still writing, so speaking can begin before the whole answer is complete.

`VoiceCoordinator` owns one speech session at a time. Starting a listening session hushes current speech. Stopping, replacing, or failing a turn also stops its speech path.

While speech is playing, `VoiceFocus` requests transient audio focus with ducking and releases it afterward. The intended result is that other audio lowers while iCode speaks and returns afterward. Actual focus, ducking, interruption, and restoration behavior is **Needs Verification** on real devices and media apps.

## Live conversation

**Status: Needs Verification**

`LiveVoiceCoordinator` runs one live conversation at a time, over either `PipelineLiveSession` (any listener, any assistant, any voice) or `OpenAiRealtimeSession`. The microphone stays open while the assistant speaks or works. One rule holds for both: **a sound never touches the assistant's work; only recognized words do.**

| What is heard over the assistant | What happens |
|---|---|
| A click, a cough, a door (under about 320 ms) | The voice softens for a moment and goes on |
| A longer sound with no words in it, a hum, or "okay" | The voice pauses and goes on from the same place |
| "Okay" or "yes" after the assistant asked something | It is the answer |
| "Quiet", "wait" | The voice stops; the work goes on |
| "Stop", "cancel" | The voice and the work stop |
| Anything else, while it has only talked | It stops, and answers that |
| Anything else, once it has used a tool | The work goes on; the words are sent when it is done |

`DualStageBargeIn` decides only whether to listen, and `SpokenOver` what the words mean. A tap while the voice speaks silences it and listens; a tap while it only thinks cancels. A phone call or unplugged headphones quiet the voice and never stop the work.

**A question that waits is listened to.** `Asked` is the one question that waits, whoever puts it: the assistant's approval, pause or questions, an MCP server's, or a coding agent's own. The bubble shows it, the voice reads it, and a tap or a word answers it. Once it has been read, live voice listens for its answer as in the user's own turn, for as long as it waits.

| What is said to a question | What happens |
|---|---|
| "Yes", "okay", "हाँ" and their like (`SpokenAnswer`) | The same as the coloured button |
| "No", "नहीं" and their like | The same as No; the assistant goes on without it |
| Any words, to the model's own question | They are the answer |
| Something else | The work stops, and the words are sent at once |
| Nothing, a noise, or the question itself heard back | It goes on waiting |

Only a tap allows what is asked each time (such as removing an app), what Android asks next, and what a server asks. A question of another chat is shown, and no word answers it. Spoken answers are in English and Hindi so far.

**A video or music ends nothing.** A video that plays as live voice opens, or begins during it, goes on, and iCode goes on listening (`OtherSound`). It is as loud as before while nobody talks. From the user's first sound until their words are sent, and while the assistant talks, iCode holds the sound with ducking, and Android makes the video very quiet.

**Two microphones.** `FullDuplexAudioSession` keeps the phone's call microphone open. Its echo canceller takes out what the phone itself plays, so it alone tells whether the user speaks (`UserVoice`, `LocalHearing`): on `Infinix X6881` it counted next to no speech in more than 30 hearings of about 7 s over a video at full volume. But it cut up what was said over that video, so that next to nothing above 1 kHz was left and no word was recognized. So while live voice waits for the user and another app plays, the plain microphone is open beside it, and the words are read from that one. Alone, the plain microphone takes a voice in the video for the user, even with the video lowered. A phone that gives only one microphone goes on with the call's. Both at once, the user's own voice over a video, and other phones are **Needs Verification**. A debug build logs how loud speech and the rest were on both in each offline hearing, never the words.

During a phone call the microphone is muted, since what is said there is not for the assistant, and opens again when the call is over (Android 12 and newer). A tap on the microphone opens it earlier.

Between two hearings the microphone stays open when this phone's own recognizer listens, so the start of a sentence is not lost (`LiveEars`). A recognizer with a microphone of its own still closes it for a moment.

With OpenAI Realtime the server is told neither to answer nor to interrupt by itself (`create_response` and `interrupt_response` are off) and to reduce background noise. `RealtimeConversation` pauses the sound when the server hears something, and decides once the transcript arrives. This path is tested against a local server only, never yet against OpenAI's.

## Microphone, audio focus, and background ownership

**Status: Needs Verification**

The microphone has two separate ownership concepts:

1. A recognizer or `SpeechMicrophone` opens the actual audio input only during a hearing.
2. `PhoneForegroundService` can hold Android's microphone foreground-service eligibility while iCode is away from the screen.

The foreground service does not continuously record audio. It publishes whether the background microphone type was successfully acquired. `VoiceCoordinator` checks the `RECORD_AUDIO` permission and requires either a visible iCode screen or that foreground-service state before listening.

Android restricts starting microphone foreground work from the background. iCode requests the microphone service while the app is visible and can request it again from the bubble. If Android recreates the service while iCode is away, it may run without microphone eligibility; the user is then told to open iCode once.

Real microphone contention, permission revocation, privacy indicators, background-start restrictions, provider switching, audio focus, and OEM behavior are all **Needs Verification**.

## Retention and data flow

**Status: Needs Verification**

The local media-retention behavior is implemented. Real-provider retention and end-to-end no-audio-persistence evidence remain outstanding.

The important distinction is between audio and chat text:

- iCode does not intentionally persist raw microphone PCM. Streaming frames are passed to the provider; upload recognition holds PCM in memory only until the hearing ends or reaches its limit.
- iCode does not intentionally persist synthesized speech audio. It is streamed or held for playback and then released.
- Partial recognized words can appear in the UI while listening. Cancelling a hearing drops its unfinished recognition state.
- Recognized text that the user sends from the composer, or that the bubble sends after a completed hearing, becomes an ordinary assistant message. It is retained in the app-private chat store like typed text and is included in later model context until retention or compaction removes or summarizes it.
- The listening provider receives microphone audio according to that provider's protocol and terms. Android recognition may use an on-device recognizer or the phone's configured recognition service.
- A non-Android speaking provider receives the answer text that it must synthesize. That provider's terms apply.
- Model-facing screen text is stored as assistant tool-result text and follows the chat's retention rules. A screenshot image is passed into the current model step but is not copied into the chat's attachment store by the phone-tool path.

Local chat storage is app-private but not content-encrypted. Speech-provider keys are Keystore-encrypted. See the [privacy policy](../PRIVACY.md) for the policy-level description of these transfers.

## Android phone control

### Accessibility service

**Status: Needs Verification**

Phone control is off until the user enables it. A job can still ask for it (`PhoneControlNeededException`): the first call that needs the screen makes the turn wait on a card, “Phone Control is off”, with Not now and Turn On (`AssistantPause.Kind.PhoneControl`). Once it is on, wherever the user turned it on, the same call runs from its start, so the question about its app still comes. Not now holds for the rest of the turn, and the model goes on without the screen. This is the same for the built-in assistant and every coding agent, as `AssistantGate` does it for all of their calls. An agent cannot be given more tools in the middle of a turn, so those for the screen are offered while it is off too, and say that they ask first: of the old tools `phone_screen`, `phone_actions` and `phone_hand_over` alone, about 670 tokens more per request.

Turn On (`PhoneIntent.TurnOn`) takes one tap where Shizuku is ready; else iCode's Phone Control page opens with the next step.

Its base is a non-exported Android `AccessibilityService` that declares window-content, gesture, and screenshot capabilities. iCode declares that it is not an accessibility tool.

`PhoneService` owns the live Android connection and hosts the phone overlays. `PhoneTree` converts Android windows and nodes into platform-independent screen data. `AndroidPhoneControl` performs reads and actions, preferring accessibility node actions, then accessibility gestures, then the optional Shizuku input fallback.

The service can improve access and automation, but Android, other apps, OEM policy, restricted settings, secure windows, and sensitive accessibility views can still refuse or omit data and actions.

### What screen text is read

**Status: Partially Done**

The model-facing text view:

- includes app and system windows;
- numbers readable or actionable elements in reading order;
- reports roles, labels, selected or checked state, editing state, and available actions;
- omits hidden nodes; of what the app reports further down its page it lists the fields, choices and buttons apart (`PhoneBeyond`), and an act on one brings it into view;
- omits pure layout nodes unless their text belongs to an actionable parent;
- omits iCode's accessibility overlays;
- reports that the keyboard is open without reading keyboard keys;
- replaces a password field's value with a `password` state;
- limits traversal to 128 levels, 300 elements, and 100 characters per label.

These rules do not identify every kind of sensitive information. Ordinary visible text can include one-time codes, account information, health data, private messages, payment details, or notification content. Android can withhold sensitive accessibility nodes, but iCode has no general semantic redactor for all sensitive text.

Element numbers are valid only for the screen snapshot that produced them. iCode refreshes the node before acting and refuses a missing or stale numbered element.

### Allowed actions

**Status: Partially Done**

The assistant has a finite set of phone tools:

- read the screen as text;
- look at the screen with a screenshot;
- open an installed app;
- open supported web, telephone, SMS, email, map, store, or Settings links;
- tap or long-press a numbered element or screenshot coordinate;
- type text in a numbered field and optionally submit it: in place of what it holds, or, when asked to keep that, over what is selected there, or else after it;
- scroll a numbered element or the screen;
- press Back, Home, Recents, Notifications, or Quick Settings;
- hand a step to the user and wait for Done; and
- say what the user sees once the work is done: the app, or the answer in the floating panel.

Before each act, the floating panel gives way, or, while the user looks at it, the act waits until they close it (see [Bubble, glow, and system overlays](#bubble-glow-and-system-overlays)).

There is no model-facing arbitrary Shizuku shell tool. App launching and supported links use Android intents. Field, tap, and scroll actions prefer accessibility APIs before coordinate input.

The assistant instructions reserve passwords, payments, CAPTCHAs, permission dialogs, and withheld views for user hand-over. This is an instruction and UI path, not a complete enforced classifier. Numbered-element actions have package and surface refusals, but coordinate taps do not apply all of those element checks. Shizuku can also be tried after an accessibility action or gesture fails. Those gaps make direct-coordinate, sensitive-view, and fallback safety **Needs Verification**.

## Shizuku

**Status: Partially Done**

Shizuku is optional. When installed, running, and allowed by the user, iCode binds a non-daemon Shizuku UserService with shell identity. It can:

- help enable iCode's own accessibility service, including the restricted-settings step where supported, and recover it after Android marks it as crashed by briefly removing and re-adding it in Android's enabled-services list;
- inject a restricted set of internal `input` commands for taps, swipes, text, and keys when accessibility fails; and
- take a `screencap` screenshot when the accessibility screenshot path fails.

Accessibility remains the primary screen-reading and action engine. Shizuku is a fallback, not a separate model-facing command system.

The Shizuku binder, setup flow, shell permissions, reboot behavior, restricted-settings behavior, input fallback, and screenshot fallback are **Needs Verification** on real devices. The automatic fallback after an accessibility refusal also needs an explicit safety rule because shell input can reach views that accessibility withholds. Completing that rule is tracked in [Phone-control safety and capture completion](roadmap.md#phone-control-safety-and-capture-completion).

## Bubble, glow, and system overlays

**Status: Needs Verification**

The floating assistant — the bubble, the pear, and its panel — is always there in iCode, and over other apps while phone control is on. One switch turns it off: Floating Assistant in Settings › Assistant. It is one piece of code with two hosts (`PearHost`), exactly one at a time:

- **Phone control on:** the accessibility service holds it, in iCode too, in `TYPE_ACCESSIBILITY_OVERLAY` windows, with the edge glow, the cursor and pictures of the screen.
- **Phone control off:** iCode's own window holds it (`PearInICode`), in windows of its activity, with none of those and no permission to ask for. They go out of sight with iCode.

Its place and the words typed are saved, and go along when it changes hands. iCode's screen says which page is open (`PearGround`): the bubble is away on the set-up pages and on the assistant's page, which draws the pear itself (`ChatPear`): large over an empty chat, and otherwise small, on the message field, where it rises with the keyboard. It shows what the bubble would, and how a turn ended. It listens to the chat's microphone, as the bubble does to its own. A tap (`PearTap`) stops reading aloud, or leads to the step asked about or running, to the chat it is about, or to the newest message. While live voice is on, its own pear stands there instead. With Floating Assistant off, only the empty chat has it.

Live voice has the same pear (`LivePear`), in a light that has the colour of the phase and grows with the sound. Over apps and iCode's pages the bubble itself goes to the middle, over iCode's bars, and grows (`LiveVoiceArcDome`), with Mute and End beside it. It stays so from the first word to the last, also while the assistant works on the phone. Over it stands one bubble with one thing to read (`liveWords`): the user's words while they say them, the step being done, the answer while it is read, or the question that waits, with its buttons (`AskedBubble`). While nobody talks the pear is calm (`LiveVoicePhase.Awaiting`), and it listens, its hand to its ear, only while the user speaks. What the pear shows by itself is not written. A tap interrupts, or opens the chat; while a question waits it opens the chat. When a turn ends nothing opens by itself, since the answer was said. After End it goes back to its edge. Made small on the chat page, it has over it only what the chat does not: the words being spoken, that nothing was caught, an error. In the chat live voice opens as a whole page (`LiveVoiceStage`), where the words have room for three lines before they move the pear, and a low screen makes it smaller; a question stands there in place of the words. When it listened and no word came, the pear is confused and says so. The screen also says what stands on that page (`PearRoom`): the bubble stands on its foot bar or the keyboard, beside the Explorer's rail, and gives way to the tool dock and a list's +. Under an open sheet it rests at the edge when idle and takes no touch. What the panel asks Android for it asks through an activity of its own, in iCode too; iCode's screen answers only what its own pages ask.

None of its windows use Android notification bubbles or `TYPE_APPLICATION_OVERLAY`, and iCode does not request the general “draw over other apps” permission for them.

What the bubble shows, and in which order, is in [The assistant's pear](design-and-navigation.md#the-assistants-pear). A tap silences speech while it speaks, and opens a question that was being read; otherwise it opens the floating panel and, when the microphone is allowed and nothing is at work, starts listening. Only the bubble drags: it docks on the nearest edge, or, dropped on the target, is put away with the glow, stopping work in hand. The switch shows it again, and so does the foreground-service notification while phone control is on. The empty corners of its 64 dp square take touches too.

The floating panel (owner's design, 2026-12-03) is a card at the bottom, above the keyboard and the navigation bar. Its header opens the chats sheet, the model sheet, a new chat, and the chat in iCode. Under it is the chat iCode shows, drawn by the chat page's own view: replies, steps, the cards of what the turn waits on, and failures with Try Again. Answers stay in the panel, read aloud as Spoken replies says. The field has Talk at its start and, at its end, Stop while a turn works, Stop reading while an answer is read aloud, Send, or the microphone, with the keyboard while it listens and + for files. While it listens, a line of light runs over the field and the words heard so far show in it. Over a new chat it offers “What's on this screen?” and the two latest chats; nothing is read or sent to show them. While phone control is off, the first of them says so and turns it on, and This screen under + is grey, says Off, and asks for it. Turned on in one tap, the panel opens again in the service's hands with the words typed. Talk listens again after each answer is read, until it is tapped off, the panel closes, or nothing is heard. A touch outside the panel, Back, or its handle pulled down closes it, and nothing heard is sent then; the handle pulled up gives the chat more of the screen. Its sheets are iCode's own: the chats sheet without Share, since Android's share sheet is the app's to show, and Manage Providers opens iCode's providers page. + opens the attach sheet with a Screen tile, a picture of the screen under the panel, which gives way for it; photos, files and the camera are picked by the phone's own pickers through `PhonePickActivity`, an activity with no view of its own in a task of its own.

A turn that acts on the phone works hands-off. Before its first act, the panel gives way and listening stops; the glow, the acting bubble, and the turn's step at the bottom show while it works, the step taking no touch. A question shows in the same small bubble as in live voice, over the pear; what the user has to do themselves is one line at the top. "Allow once" for an app is in the chat. While a question waits nothing glows. Opening the panel meanwhile lets the user look: the turn's next act waits until they close it. When the turn ends, the user sees the app with a Done note — the reply's first line and Chat, for five seconds — or the panel with the answer. The assistant chooses with `phone_done` (`app` or `answer`); without it, a reply on one line of at most 120 characters leaves the app, and a longer one opens the panel. A turn that failed opens the panel; one the user stopped shows nothing more.

The phone-control notification offers Show assistant while the bubble is put away and Turn off. Active assistant work has its own notification with work status, stop controls, and questions. These are separate notifications.

Trusted-window behavior, touch pass-through, keyboard focus, Back in the panel, the panel's window growing to the whole screen only under a sheet or a picture, the pickers' activity, the Screen capture, the hands-off hand-back and Done note, Talk, rotation and insets, drag placement, process reconnection, and OEM overlay policy are **Needs Verification**.

## Screenshots

**Status: Partially Done**

`phone_look` requests a screenshot when the chosen model accepts images. `phone_screen` adds one only when the accessibility tree has no readable elements. Screenshots are converted to JPEG and reduced so the longest side is at most 1,280 pixels. Screenshot coordinates are mapped back to display coordinates for taps.

On Android versions below 14, iCode hides its bubble and glow for one frame before the accessibility screenshot and restores them afterward. On Android 14 and later, the current implementation still uses full-display `takeScreenshot`; it does not yet use the per-window capture API intended to guarantee capture beneath accessibility overlays. Completing or deliberately retiring that requirement is tracked in [Phone-control safety and capture completion](roadmap.md#phone-control-safety-and-capture-completion).

If the accessibility screenshot fails, `AndroidPhoneControl` can try Shizuku `screencap`. Accessibility failures are currently reduced to no picture; the app does not preserve a distinct secure-window, rate-limit, or platform error for the model. Typed failures are required by [Phone-control safety and capture completion](roadmap.md#phone-control-safety-and-capture-completion).

Password redaction applies to the accessibility text tree, not screenshot pixels. A screenshot can contain visible passwords or other sensitive information. It is not semantically redacted before being sent to the selected AI provider. Secure-window behavior, overlay exclusion, Shizuku fallback, stale-coordinate handling, and sensitive-pixel safety all **Needs Verification**.

## Permissions and approvals

**Status: Needs Verification**

Android permission boundaries remain user-controlled:

- the user grants `RECORD_AUDIO`;
- the user enables iCode's accessibility service;
- the user grants Shizuku access separately;
- Android may require Allow restricted settings for an APK installed from a file; and
- phone storage access follows Android's storage permission path.

Phone reads are read tools and do not ask per read after phone control is enabled. An action is assigned to the app place it affects. Under **Ask first** and **Auto in workspace**, opening an app or acting in it asks the user. “Allow in app” remembers that app for the current chat. Under **Full access**, ordinary phone actions run without per-call approval.

Do not assume the assistant asks before every phone action. Approval mode and per-chat grants can intentionally authorize broader access. OS permission screens are still Android-controlled, and iCode's model instructions direct the assistant to hand permission dialogs to the user.

## Foreground service and process lifetime

**Status: Needs Verification**

While phone control is on, `PhoneForegroundService` runs as ongoing foreground work and raises the process's importance. On supported Android versions it uses the special-use service type, adding the microphone type only when Android permits it. The service starts foreground work immediately to meet Android's startup deadline.

The service returns `START_NOT_STICKY`. Android may stop the service or kill the process, and iCode does not claim automatic restart or guaranteed survival. A recreated service can return without microphone eligibility while iCode is away. Reboot, force-stop, notification denial, process death, service recreation, and restoration of active work are **Needs Verification**.

## Implementation paths

The primary implementation is in:

- `app/src/main/java/dev/icode/mobile/domain/voice/` — provider capabilities, voice state, spoken-turn rules, and shared failure words
- `app/src/main/java/dev/icode/mobile/data/voice/` — process-scoped voice coordination
- `app/src/main/java/dev/icode/mobile/data/voice/speech/` — recognition engines, TTS engines, microphone, player, audio focus, provider store, and provider owner
- `app/src/main/java/dev/icode/mobile/domain/phone/` — screen models, text formatting, place and refusal rules, screenshot coordinate rules, setup state, and overlay state
- `app/src/main/java/dev/icode/mobile/data/phone/` — accessibility service, Android control, screenshot capture, launcher, foreground service, and coordinator
- `app/src/main/java/dev/icode/mobile/data/phone/shizuku/` — Shizuku client and shell UserService
- `app/src/main/java/dev/icode/mobile/data/assistant/tools/PhoneTools.kt` — model-facing phone-tool allowlist and app-place integration
- `app/src/main/java/dev/icode/mobile/ui/phone/` — bubble, panel, edge glow, and accessibility-overlay windows

## Authoritative Internal / UI / Cooperative architecture (#81–#86)

Phone control uses one shared capability matrix, deterministic router, policy store, and redacted audit trail across the native assistant and all six coding agents (`OpenCode`, `Claude Code`, `Codex`, `DeepSeek Harness`, `Antigravity`, `LarpCode`) via `AgentMcpBridge`:

- **Internal layer (`ControlLayer.Internal`):** Uses Android system APIs directly with zero screen observations — `phone_capabilities`, `phone_foreground`, `phone_packages`, `phone_launch` (also backing `phone_open_app` / `phone_open`), and `phone_clipboard`. Ready Internal tools (`phone_capabilities`, `phone_packages`, `phone_launch`, `phone_clipboard`) remain available even when Accessibility Service is off.
- **UI layer (`ControlLayer.Ui`):** Accessibility tree + Set-of-Mark screenshots. A control keeps its number for as long as it exists, and each act finds it on the screen as it is then; when it is gone, the act is rejected with `[SCREEN_CHANGED]` before touching the screen (`#83`, `#93`). A refused action brings the screen as it is now, and the actions after it in the same reply are not run. A batch that stopped early counts as refused.
- **Cooperative layer (`ControlLayer.Cooperative`):** Combines Internal addressing and UI observation (read-only duplicate probe, cross-app clipboard transfer, build/install/launch/verify, and FileProvider file sharing).
- **No silent fallback & no guessed identity:** Internal failures return typed errors (`NOT_FOUND`, `AMBIGUOUS`, `PERMISSION_DENIED`, `BACKGROUND_RESTRICTED`, `NOT_EXPORTED`, `UNSUPPORTED_TYPE`, `UNAVAILABLE`, `SCREEN_CHANGED`, `VERIFY_FAILED`, `TIMEOUT`, `USER_INTERRUPTED`, `HAND_OVER`). Ambiguous app labels return canonical candidates without launching.
- **Shared policy & audit (`#82`):** Per-category tiers (`Free`, `Notify`, `Confirm`, `Never`) live in `AgentPolicy.phoneTiers` (persisted by `AgentPolicyCoordinator` and editable in `Settings › Assistant › Phone Control`, cross-linked from `Settings › Assistant › Rules`). `AssistantGate` enforces `Never` (`[PERMISSION_DENIED]`) and `Confirm` even under Full access. `PhoneAuditLog` keeps bounded, redacted execution entries. What a call needs of these tiers is worked out in one place, `PhoneNeeds`, from what the call will do: a phone tool without a group is refused, and of several steps the strictest decides.
- **Package visibility honesty (`#84`):** `PhonePackageCatalog` uses `PackageManager` with `<queries>` only — `QUERY_ALL_PACKAGES` is **not** declared — reporting `visibility_complete: false` unless Shizuku is already `Ready` and the caller explicitly sets `use_shizuku=true`.
- **Launch & intent safety (`#85`):** `PhoneIntentLauncher` enforces `android:exported` checks (`NOT_EXPORTED`), blocks raw `file://` URIs (`UNSUPPORTED_TYPE`), grants workspace/storage files exclusively via `FileProvider` (`${applicationId}.files`) with `FLAG_GRANT_READ_URI_PERMISSION`, verifies foreground matches via `#83`, and supports read-only `probe_duplicates`.
- **Clipboard privacy (`#86`):** `PhoneClipboard` returns `[BACKGROUND_RESTRICTED]` honestly on Android 10+ background reads (never empty success), marks sensitive writes with `ClipDescription.EXTRA_IS_SENSITIVE` (explicitly documented as a visual privacy hint, not access control), performs read-back verification, supports in-memory `undo`, and redacts content to MIME type + character count across summaries, narration, logs, and audits.

### Capability status table (P0 vs Deferred P1/P2)

| Capability | Layer | Tool(s) | Status | Honest note |
|---|---|---|---|---|
| Capability matrix & redacted audit | Internal | `phone_capabilities` | **Done** (unit-tested) | Works with Accessibility Service on or off. |
| Foreground observer | Internal | `phone_foreground` | **Done** (unit-tested) | Requires Phone Control service. |
| General Android package catalog | Internal | `phone_packages` | **Done** (unit-tested) | `PackageManager` `<queries>` only (`visibility_complete: false`); optional Shizuku `pm list packages`. |
| Typed launch, intent resolve & duplicate probe | Internal / Cooperative | `phone_launch` (`phone_open_app`, `phone_open` aliases) | **Done** (unit-tested) | Exported check, `FileProvider` grants, foreground verify when service is on. |
| Typed clipboard get/set/clear/undo | Internal / Cooperative | `phone_clipboard` | **Done** (unit-tested) | Read default `Confirm`; write default `Notify`; always redacted; `BACKGROUND_RESTRICTED` honest. |
| Screen reading & UI interaction | UI | `phone_screen`, `phone_look`, `phone_tap`, `phone_type`, `phone_fill`, `phone_actions`, `phone_scroll`, `phone_drag`, `phone_pinch`, `phone_key`, `phone_wait`, `phone_hand_over`, `phone_done` | **Done** / **Needs Verification** | Real-device OEM/secure-window limits remain documented below. |
| Settings & device state read/write (`settings_device_state`) | Internal | `phone_settings` | **Done** (unit-tested) | Battery/display/audio reads; brightness/rotation require `WRITE_SETTINGS`, read-back verified. |
| Active notifications (`notifications_access`) | Internal | `phone_notifications` | **Done** (unit-tested) | Requires user-enabled Notification Access; active notifications only (no history); bodies redacted from audits. |
| Scoped media & SAF documents (`media_file_query`) | Internal | `phone_media` | **Done** (unit-tested) | API-scoped `READ_MEDIA_*` / `READ_EXTERNAL_STORAGE` (<=32) + persisted SAF document URIs; no unrestricted storage added. |
| Package management (`package_management_ops`) | Internal | `phone_package_ops` | **Done** (unit-tested) | Inspect/App info/verify; system-confirmed `PackageInstaller`/`ACTION_DELETE`; Shizuku-only `force_stop`; always confirms mutating ops. |

### Structural operation-cost comparison (matrix design vs UI-only baseline)

These figures reflect the **structural contract** declared in `PhoneCapabilityMatrix` and enforced in unit tests (not fabricated wall-clock benchmarks):

| Task | Legacy UI-only baseline | Routed Internal / Cooperative design | Structural guarantee |
|---|---|---|---|
| Identify foreground app / activity | 1 `phone_screen` tree read (full DOM/accessibility text) | 0 screen observations (`phone_foreground`, 1 round trip) | Exact package/activity |
| List/inspect installed apps & duplicates | Launcher scrolling + screenshots (multi-step) | 0 screen observations (`phone_packages`, 1 round trip) | Canonical package IDs, duplicate list, honest `visibility_complete` |
| Open known app / deep link / share file | Launcher tap + settle + visual confirmation | 0 screen observations (`phone_launch`, 1 round trip) | `AMBIGUOUS` refuses to guess; `NOT_EXPORTED` enforced; `#83` foreground check |
| Read/write/clear/undo clipboard | Focus app + long-press menu + paste/copy UI taps | 0 screen observations (`phone_clipboard`, 1 round trip) | Redacted narration/audit; `BACKGROUND_RESTRICTED` honest; read-back verify |
| Stale UI tap after dialog/navigation | Hits wrong element silently | Rejected pre-action (`[SCREEN_CHANGED]`, 0 wrong taps) | The control is found again by its number, or refused |

## Automated coverage and verification gaps

**Status: Partially Done**

Current JVM coverage includes:

- speech provider storage, selection, key handling, and capability splits;
- fake WebSocket and HTTP protocol behavior for recognition providers;
- fake HTTP and socket behavior for TTS, including Azure SSML/WAV and ElevenLabs streaming and listings;
- sentence ordering, playback helpers, WAV parsing, silence, and session ownership;
- screen-tree filtering, numbering, password handling, bounds, and labels;
- phone-tool routing, settled-screen results, image coordinate scaling, app-place approvals, and hand-over;
- phone setup decisions and overlay state rules.

The main test locations are:

- `app/src/test/java/dev/icode/mobile/data/voice/`
- `app/src/test/java/dev/icode/mobile/data/voice/speech/`
- `app/src/test/java/dev/icode/mobile/domain/phone/`
- `app/src/test/java/dev/icode/mobile/data/assistant/tools/PhoneToolsTest.kt`
- `app/src/test/java/dev/icode/mobile/data/assistant/AssistantGateTest.kt`

Real cloud providers, Android speech and playback services, accessibility behavior, sensitive and secure windows, screenshots and overlay exclusion, Shizuku, background microphone use, bubble windows, OEM policy, and process pressure remain outside automated proof. Their canonical requirements and evidence live only in [Voice providers and devices](roadmap.md#voice-providers-and-devices), [Phone-control safety and capture completion](roadmap.md#phone-control-safety-and-capture-completion), and [Phone-control real-device safety](roadmap.md#phone-control-real-device-safety).

## Security and privacy boundaries

The [privacy policy](../PRIVACY.md) explains what audio, recognized text, screen text, screenshots, and TTS text can leave the device. The [security policy](../SECURITY.md) explains supported versions, reporting, and scope.

Keep these boundaries in mind:

- Enabling phone control gives iCode's accessibility service broad visibility and action capability on the unlocked phone.
- Screen text can go to the selected chat provider during phone work and can remain in retained tool-result text. Screenshots can contain more than the text tree and are not semantically redacted.
- Raw microphone audio goes to the selected listening provider unless Android performs recognition on device. TTS answer text goes to the selected speaking provider.
- Submitted recognized text becomes retained assistant chat text. It is not treated as transient raw audio.
- Full access and remembered app grants can remove ordinary action prompts.
- Shizuku grants shell-level input and screenshot capabilities beyond ordinary accessibility behavior.
- Android and app restrictions remain security boundaries; current fallback behavior does not prove that every sensitive surface is protected.
- Use phone control only while the device is unlocked and under the user's supervision. Locked-screen operation is not supported.
