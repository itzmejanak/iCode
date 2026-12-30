# The pear replaces the bubble: the plan

Status: **part 1 (the floating bubble) is built, steps 1 to 7. Part 2 (the pear everywhere) is approved on 2026-12-30, with every proposal of section 13, and is being built.** The todo list is at the start of [part 2](#part-2-one-assistant-everywhere).

The look, the moments and the movement are on the design page, [Pear Assistant](../design/purposed/Pear%20Assistant.html). This file says how they get into the app, what goes, and how each step is checked.

## 1. The goal

Today's floating bubble (`PhoneBubble`: iCode's mark, a ring, bars, a dot) becomes the pear. One bubble, one drawing, one rule for what it shows. No switch between old and new: the old one is deleted in the step that brings the new one.

**Stays exactly as it is:** what a tap and a drag do (one exception, 4.3), the target that hides the bubble, the step's words beside it, the panel, the glow, the cursor, the saved place, hiding for screenshots, and letting the assistant's own taps through.

## 2. What I found in today's code

Found by reading, not yet seen on a phone. Each gets a test that fails first, where a test can show it.

| # | Today | Where | Solved in |
|---|---|---|---|
| 1 | A phone job stopped from the notification can still say "Done": only the panel's own Stop is known to the bubble. | `BackgroundWork.kt:184`, `PanelControl.kt:128`, `PhonePresence.kt:249` | step 4 |
| 2 | A job that failed in another chat than the one shown looks like one that finished. | `PanelControl.kt:275` | step 4 |
| 3 | Voice muted, or its connection lost, while iCode works on the phone: the bubble looks idle. | `PhoneOverlay.kt:73` | step 4 |
| 4 | A job that fails while the user is in another app: the bubble shows nothing. | `PhonePresence.kt:255` | step 7 |
| 5 | Nothing places the bubble again when the phone is turned or its display size changes, so it can stand off the screen. | `BubblePlacement.kt:39`, no listener | step 5 |
| 6 | At the bottom near a corner, the step's words can run off the screen. | `BubblePlacement.kt:200` | step 5 |
| 7 | Resting at the bottom, it lies on Android's three buttons, over Home when it stands in the middle. | `BubblePlacement.kt:197` | step 5 |
| 8 | The step's words take touches meant for the app under them; the docs say they take none. | same window as the bubble | step 5 |
| 9 | In a right-to-left language, bubble and words change places. | `PhoneBubble.kt:110` | step 5 |

## 3. How it is built

**One source for the drawing.** `design/bubble/build.py` already draws every picture. It also writes one file for the app, `assets/pear/pear.json`: the parts as small SVGs, the poses and the movements of the 13 states the bubble uses. Nobody redraws the pear in Kotlin, so page and app cannot drift apart. The UI check fails when the file is older than its source.

**No new library.** AndroidSVG, which already draws iCode's file icons, turns each part into a picture once per accent colour. After that only positions change.

| New file | What it does | Size |
|---|---|---|
| `domain/PearState.kt` (was `domain/phone/BubbleState.kt`) | Which state shows, its words for screen readers, how long it stays | ~150 lines |
| `designsystem/pear/PearPose.kt` | Poses, the way between two poses, movement as a sum of time, accent shades | ~150 |
| `designsystem/pear/PearStage.kt` | What it wears and how it moves at any moment, from one state to the next | ~190 |
| `designsystem/pear/PearArt.kt` | Reads the file, makes the pictures, off the main thread | ~60 |
| `designsystem/pear/Pear.kt` | Draws it: `Pear(state, key, mirrored, moving, landings)` | ~200 |
| `ui/phone/BubbleSpot.kt` | Where it and its words stand: only sums | ~100 |
| `ui/phone/BubbleDrag.kt` | A drag, and the target that puts it away | ~40 |

| Other way | Why not |
|---|---|
| Drawing it again in Compose | A second pear that drifts from the first. It is the way out if AndroidSVG draws a part wrongly; the data stays the same. |
| Lottie or Rive | A new library, and today's art would have to be made again. |
| Ready-made picture frames | 13 states × every accent a user can pick. |

**The keys are badges**, as "?", done and error are: one disc, one size, one place, in the accent. What is drawn on it is black or white, whichever reads better, by the app's own rule for text on the accent (`AccentColorRules.onColor`). In all 21 accents tried the contrast is at least 4.5.

**The accent keeps the pear's own sums.** The app's `Oklch.color` would turn the leaf's golden light pale (`#ffc21f` to `#fecc85`). So `Oklch` gets one small function that keeps it strong. An accent close to black or white, which a user can type, is brought to where leaf and signs can be seen. Tested for the 8 presets, the other builds' accents, light theme, black and white.

## 4. The rules

### 4.1 What shows

The order is the table "What the bubble shows, and when" on the design page: finger, question, microphone, reading aloud, phone, command, thinking, failed, finished, hello, resting, idle. It is one function without Android in it, tested row by row.

It uses only what the app knows already, plus one new fact: `AssistantTurnEnd` says **how** a turn ended (finished, failed, stopped), told by the two places that end turns. That replaces the guesswork behind faults 1 and 2, and `PhonePresence.stopped` goes.

**What each one goes by.** Found with a real chat (Codex, GPT-6-Luna) and by reading how every coding agent and every model provider reports its work:

| State | Shown when |
|---|---|
| Speaking | sound is really playing. That a voice is ready is not enough |
| Working | a command runs, from any agent and under any name it gives its tools. One that is over at once still shows for its moment |
| Done, Hello | their time counts only while they can be seen: an answer that is read aloud ends first |
| Error | the turn failed, also when an agent went away without an answer or its model was cut off |
| nothing | the turn was stopped, by the user or by the agent itself |

Every agent's tool names go through one list (`AssistantToolName`), so a command is a command in the pear, the chat and the panel.

Seven drawn states were left out of part 1, because nothing showed them. Part 2 gives each of them a real moment.

### 4.2 What screen readers hear

| State | Words |
|---|---|
| Idle, Hello, Tucked, Pressed | iCode assistant |
| Listening, Thinking, Acting, Speaking | as today |
| Working | Assistant running a command |
| Asking | what it does, then "a question waits", as today |
| Done | Assistant finished |
| Error | Assistant stopped with an error, tap to see why |

### 4.3 The one change to a tap

When a question is being read aloud, today's first tap only stops the voice. The pear shows "?" then, so that tap stops the voice **and** opens the question.

### 4.4 Size and place

| | Today | The pear |
|---|---|---|
| Size | 52 dp, a full circle | 64 dp with room for the sign; the body itself is about 39 dp wide |
| From the side | 12 dp | the same to the eye: its box goes to the edge, as 12 dp of it are empty |
| From the bottom | 10 dp | the same to the eye: 8 dp |
| Resting at the side | half hidden | half hidden |
| Resting at the bottom | half hidden | 3/8 hidden, so the eyes stay over the edge |
| Edge with Android's three buttons | sinks over them | only fades, and stays above them |
| Hide target | 52 dp, tied to the bubble's size | 52 dp, its own size |
| Saved place | edge, and how far along it | read as it is; nothing to convert |

### 4.5 Speed and battery

- Movement is only drawing: no new layout, nothing composed again for each frame. Today's bars do that for every frame.
- It moves while something goes on. Idle, Asking, Done and Error stand still after 10 seconds, and nothing runs then.
- It also stands still while the panel covers it, while it is hidden, and when Android's animations are off.
- It never holds up the assistant. Phone control already leaves iCode's own windows out of what it waits for (`PhoneService.kt:195`).

| Limit | Must hold |
|---|---|
| Resting | 0 frames drawn in 30 seconds |
| Working for a minute | not more processor time than today's bubble, which turns a ring all the time |
| Smoothness | not more late frames than today |
| First time shown | drawn within 0.1 s, nothing on the main thread. Measured in step 3, see there |
| App size | less than 100 KB more |
| Phone control | the proof jobs take the same time as before |

If a limit is missed: first the body becomes one ready picture, then the movement runs at 30 frames a second. Not before it is needed.

## 5. The steps

Each step: a failing test first, only the files it names, its own tests, then all tests, lint, both checks and a debug build. Shown to the owner, then one local commit. Going back is undoing one commit.

Several files stand just under the 300-line limit (`PanelControl` 300, `AssistantTurns` 299, `AgentTurnRunner` 297, `PhoneOverlays` 295). What a step adds there takes something else out, and the limit is not raised.

### Step 1. One source (built)
- **Does:** `build.py` writes `pear.json`, and has `--check`, which the UI check runs.
- **Files:** `design/bubble/build.py`, `app/src/main/assets/pear/pear.json` (41 KB), `tools/check-ui-consistency.sh`, `PearFileTest.kt`.
- **Checked by:** the 13 states and 5 keys are complete, every part named exists, and a changed drawing with an old file fails the check. The pictures on the page stay the same, byte for byte. Put together from the app's file alone, all 13 states are the design's own pictures.
- **Found on the way:** Gradle did not know that tests read the app's assets, so a changed asset alone ran no test again. Now it does (`app/build.gradle.kts`), for the icons and grammars too.

### Step 2. The sums (built)
- **Does:** `PearPose.kt` and the function in `Oklch.kt`. Nothing uses them yet.
- **Checked by:** poses at the start, middle and end of a change; each movement at set times; colours equal to those `build.py` gives, for 21 accents it writes to `app/src/test/resources/pear/accents.json`.
- **Also measured once:** all 19 movements, the swing of a change and the blink against Chrome drawing the design page, 40 times each: the same.
- **One thing better than the page:** a movement can fade to the pose, so standing still after 10 seconds is no small jump.

### Step 3. The pear on a phone, beside the app (built)
- **Does:** `PearStage.kt`, `PearArt.kt` and `Pear.kt`, shown on a test page in the debug build only: all states, both directions, light and dark, moving and still. The page went again with step 6.
- **Checked by:** photos of the page against the design drawn by Chrome: 13 states and 5 keys, both directions, no whole spot differs.
- **Found on the way:** a clock that rests early cut the end off a sign's pop, so "?", "✓" and "!" stood a hair too large. What has begun is now brought to its end.
- **Measured (debug build):** pictures for one accent take 0.25 to 0.3 s, once, as the app starts; the bubble asks for them 3.3 s into that start. Later, another accent takes about 85 ms, and the pear keeps the old one until then. So the limit of 0.1 s is missed once for each start of the app. Several cores do not make it faster. To be measured again in the release build.

### Step 4. What it shows (built)
- **Does:** `BubbleState.kt`, and how a turn ended (`AssistantTurnEnd.kt`). Solves 1, 2 and 3.
- **Also solved:** a coding agent's command that had ended still counted as running; a turn that failed in a chat not shown lost its reason. Now a tap opens that chat, and it says why.
- **Checked by:** every row of the table and each pair where two are true; quick changes with a made-up clock; the three faults.

### Step 5. Where it stands (built)
- **Does:** the sums of the place, in `BubbleSpot.kt`. Solves 5 to 9.
- **Built simpler than planned:** the bubble's window is only the pear's square, always counted from the top left. The step's words have a window of their own that takes no touch. So nothing depends on Android 13, and a right-to-left language changes nothing.
- **Checked by:** each edge, both ways up, with and without the three buttons, long words in each corner, a size change.

### Step 6. The change (built)
- **Does:** `PhoneBubble` draws the pear at 64 dp, with Idle, Pressed, Tucked, Listening, Thinking, Acting with its keys, Speaking and Asking, and the tap of 4.3. It leans with the finger that drags it, and lands with a hop.
- **Found on the phone:** half hidden at a side, the bubble stands where a sideways swipe is Android's Back, which took the drag away; the old one had this too. Its own square is now kept out of that gesture, as iCode's floating pills are.
- **Gone:** the mark in the bubble, `Ring`, `Spinner`, the amber dot, `ActingBubbleIcon` and `actingKeyIcon`, `describe`, the listening and pressed sizes, `IcodeSizes.BubbleRing`, and step 3's test page. `Waveform` is in `PhonePanelChatRows.kt`, the only place that uses it.
- **Checked by:** nothing left that is unused; `PhoneStatusDeviceTest` brought in line and compiled. It is not run on the owner's phone without a yes, because such a test removes iCode and its data.

### Step 7. The new moments (built)
- **Does:** Working, Done, Error, Hello. Solves 4. Hello comes only when Phone Control or the bubble is turned on, not after a restart of the phone or an update. The first pear greets once.
- **Checked by:** finished, failed and stopped, each in the shown chat and in another one, with the panel open and closed; Error goes when the panel opens or a new turn starts.

Steps 8 to 10 (the rest of the list on the phone, the pear in the chat, docs and release) are now phases C and F of part 2.

## 6. What stays open

- The see-through corners of the pear's 64 dp square take touches, as those of the round bubble did.
- Everything is tried on one phone. Other makers' phones stay unproven, as `roadmap.md` says today.

## 7. What the owner decided

1. The **blue** body, not the violet one.
2. **64 dp**.
3. The two new looks: **Tucked, bottom** and the **five keys**.
4. The tap of **4.3**.
5. Two specks are gone from the drawing: a white one at the right arm, a pale line at the foot of the leaf. Nothing else in it changed.

# Part 2: one assistant everywhere

The design is on the same page, [Pear Assistant](../design/purposed/Pear%20Assistant.html), under "New: one assistant everywhere". The owner approved it on 2026-12-30.

## 8. Todo

One step at a time, top to bottom. A phase ends with the whole check, a fresh build on the phone, and the owner's look; then one local commit for each step.

- [x] **A. Plan and design**
- [x] **B. The ground everything stands on**
  - [x] B1 All 22 states in the app's drawing
  - [x] B2 The facts behind the new states
  - [x] B3 One rule for every place
- [x] **C. The same face in icons and chat**
  - [x] C1 The pear icon instead of the sparkle
  - [x] C2 The pear instead of iCode's mark where the assistant speaks
  - [x] C3 The grey sign for a stopped step
- [ ] **D. Always there inside iCode**
  - [x] D1 One bubble, two hosts (nothing to see yet)
  - [x] D2 The pear inside iCode, and its one switch
  - [x] D3 Its place among iCode's own bars, dock and sheets
  - [x] D4 The chat page: it stands on the message field
- [ ] **E. Live voice with the pear**
  - [ ] E1 Small, instead of the orb
  - [ ] E2 The full page
- [ ] **F. Proof, docs, release**
  - [ ] F1 The list on the phone, and a real chat for each state
  - [ ] F2 Docs and changelog
  - [ ] F3 The release build on a phone. Publishing only on the owner's word

**Why this order.** Everything shows states, so the states come first (B). Icons and chat (C) need only them. Living inside iCode (D) also needs the chat page's pear, so that there are never two. Live voice (E) grows out of the floating pear, so it follows D.

## 9. What is wrong today, and where it is solved

| # | Today | Where | Solved in |
|---|---|---|---|
| 1 | The assistant has four faces: the pear, a sparkle, iCode's mark, an orb. | `ToolFaces.kt:24`, `SettingsCatalog.kt:47`, `SourceControlScreen.kt:243`; 6 marks; `LiveVoiceArcDome.kt:135` | C, E |
| 2 | The sparkle also stands for "a model without a logo". | `AiIcons.kt:50`, `SourceControlSettingsScreen.kt:84` | C1 |
| 3 | The pear leaves when iCode opens, and does not exist without Phone Control. | `PhoneOverlay.kt:47`; `PhoneOverlays` is made only by `PhoneService` | D |
| 4 | Waiting to try again looks like thinking. The app knows it only as text. | `AssistantRetries.kt:60`, `CodexDriver.kt:138`, `OpenCodeWire.kt:278` | B2 |
| 5 | No internet looks like a fault of iCode. | `AssistantTurnEnd.failure` is only words | B2 |
| 6 | Live voice: "opening" and "muted" have no face. Opening even looks like Listening, before anything can hear. | `BubbleState.kt:68` | B |
| 7 | A step the user stopped is red like a failed one. | `PhonePanelSteps.kt:74`, `PhonePanelStepViews.kt:242`, `AssistantSteps.kt:198` | C3 |
| 8 | A command that ran and was stopped can say "Stopped before it ran". | `AssistantRules.kt:45` | C3 |
| 9 | Done and Error show only when the user is outside iCode. In another page of iCode they learn nothing. | `PhoneOverlays.kt`, `away = { !onScreen }` | D2 |

## 10. The nine new moments

Each has one fact behind it that the app can really know. If a coding agent does not report it, the pear does not guess.

| State | Fact | Who tells it |
|---|---|---|
| Connecting | live voice's phase | `LiveVoicePhase.Connecting` |
| Muted | live voice's phase, and nothing else goes on | `LiveVoicePhase.Muted` |
| Surprised | the user pressed Stop, or cut in while it talked | `AssistantTurnEnd.stopped`; `VoiceState.cutIns`, counted for a tap and for words said over it, never for a noise |
| Confused | a hearing ended without words | `Heard.wordless` |
| Sleepy | `AssistantTurn.waiting`, new | iCode's own retries for every provider; Claude (`api_retry`), Codex, OpenCode, LarpCode and DeepSeek (`llm/retry`) report theirs. Antigravity's protocol has no such message, so there it stays Thinking |
| Sad | Android has no internet at the moment the turn fails | asked once, in the one place where turns end, so it holds for every agent and provider |
| Celebrating | the turn took five minutes or more, and finished | the turn's start time, new |
| Excited | the chat page asked to be set up, and then it was | `rememberGreeting`: a provider or a coding agent, whichever came |
| Happy | the chat is new and empty | the page itself |

Surprised and Confused last a moment and then give way, also when something already goes on. So a break-in is seen although the pear listens again at once.

## 11. How it is built

**One rule.** `BubbleState` became `PearState`, and `ui/PearMoments.kt` keeps what only just happened (surprised, confused, how a turn ended, hello): the floating pear, the chat and live voice ask the same function. No place decides by itself.

**One bubble, two hosts.** `PhoneOverlays` holds bubble, panel, words, place and drag, and knows only `PhoneService`. It gets a small host instead:

| | Phone Control on | Phone Control off |
|---|---|---|
| Who hosts it | the accessibility service, as today | iCode's own window |
| Where it shows | over other apps and in iCode | only in iCode |
| Permission | the one that is there | none, and iCode asks for none |
| Glow, cursor, screenshots of other apps | yes | no |

Exactly one host at a time. When Phone Control is switched, the pear moves over with its place, draft and panel, which are saved already. The panel, the place and the drag are the same code in both.

| Other way | Why not |
|---|---|
| A second bubble drawn in the app's pages | Two of everything: place, drag, panel, states. They would drift apart. |
| Android's "display over other apps" permission | One more permission to ask for. The owner's rule is: outside iCode only with Phone Control. |

**Proven (D1, on a phone with Android 14):** the panel, the keyboard, Back and a drag work the same in iCode's own window. `PearHost` says who holds the windows; an activity's own window type gets iCode's token by itself. Since Android 16 Back is no key any more but a call, which the panel now takes too, in both hosts; that part no phone here could show.

**The icon** is drawn by `build.py` from the pear's own outline. `IcodeIcons.Assistant` holds its paths, and a test compares them with the drawing.

## 12. The steps

### Phase B
- **B1** `build.py` writes all 22 states. **Checked by:** `PearFileTest`; the file's size before and after (limit for the whole pear: 100 KB); the time for making the pictures at start, as measured in step 3.
- **B2** `AssistantTurn.waiting` and its start time; `AssistantTurnEnd` says stopped, offline and how long; a hearing without words as a kind. **Checked by:** one test for each agent that reports a retry, one for the providers; a turn that fails with and without internet.
- **B3** `PearState` with the order on the design page. **Checked by:** every row, each pair where two are true, the two short ones over what goes on, with a made-up clock.

### Phase C
- **C1** `IcodeIcons.Assistant` in five places, a plain model icon for models without a logo. **Checked by:** no `AutoAwesome` left in the app.
- **C2** The small pear beside a reply, on the Done note and in the reply's menu; Happy, Hello and Excited on the empty chat and the set-up pages. iCode's mark stays where it means the app: editor, About, notifications, app icon. **Checked by:** each place in light and dark, and at 200 % text.
- **C3** A status of its own, `AssistantStepStatus.Stopped`, so that every screen has to handle it; both chats and the run's line show it with the same grey sign. "Stopped before it ran" only for a step that really never began, else "Stopped before it finished". **Checked by:** stopped by the user, stopped by the agent, failed, and a run with both.

### Phase D
- **D1** The host. **Checked by:** nothing changes with Phone Control on; all bubble tests stay as they are.
- **D2** The pear in iCode, not on the first set-up pages. The switch "Floating Assistant" in Settings › Assistant replaces "Bubble" on the Phone Control page. Who had put the bubble away keeps it away. Done and Error show wherever the user does not see the chat. **Also:** the microphone's permission and "Share chat", which app and panel would both answer now, are answered once. **Checked by:** switching Phone Control with the panel open and words typed; the app going away and coming back; turning the phone.
- **D3** It stands above iCode's bars (`IcodeFloors` knows them) and gives way to the tool dock on the same edge. Under an open sheet it rests at the edge. **Checked by:** the sums of `BubbleSpot`, for each edge with dock and bar.
- **D4** On the chat page the page itself draws it, on the message field, and the floating one is away. A tap goes to the open question, the running step or the newest message. **Checked by:** never two, never none, when going in and out, with keyboard, live voice and an empty chat.

### Phase E
- **E1** The pear in the place of the orb: Mute, End, the words, a tap to interrupt stay. The light behind it follows `voiceLevel`. The orb's code goes. **Checked by:** each phase; the light only draws, nothing is laid out again for each sound.
- **E2** The full page with the pear; its five bars go. The thin bar inside the open panel keeps its bars, as there is no pear beside them. **Checked by:** as E1, and long words with large text.

### Phase F
- **F1** What was left of step 8: turning the phone, large text and display, three buttons, light app, animations off, TalkBack, a screenshot without the pear, processor time against the old bubble. Then a real chat for each state with GPT-6 Luna. **Needs the phone, and the owner for its settings.**
- **F2** `voice-and-phone-control.md`, `architecture.md`, `design-and-navigation.md`, `roadmap.md`, the orb in `Live Voice Experience.html`, the bubble in `Assistant Phone Cursor.html`, the changelog. What of this plan stays true moves there, and this file goes.
- **F3** The shrunk release build on a phone.

## 13. What the owner decided

| # | Question | Decided |
|---|---|---|
| 1 | The chat page: does it stand on the message field, or float there too? | On the message field. Floating, a tap would open the same chat over itself. |
| 2 | Is the pear in iCode on for everyone after the update? | Yes, except for who had put the bubble away. |
| 3 | When is a job long enough for Celebrating? | Five minutes |
| 4 | The button that writes the commit message: the pear icon too? | Yes, the assistant writes it. |
| 5 | The five bars on the full live voice page | They go. Pear and light say the same. |
