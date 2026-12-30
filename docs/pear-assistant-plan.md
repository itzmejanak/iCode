# The pear replaces the bubble: the plan

Status: **approved on 2026-12-30, with every proposal of section 7. The design is done. Steps 1 to 7 are built: the bubble is the pear. Step 8 is begun, 9 and 10 are not.**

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
| `domain/phone/BubbleState.kt` | Which state shows, its words for screen readers, how long it stays | ~100 lines |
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

Seven drawn states stay out: Confused, Sleepy, Happy, Excited, Celebrating, Surprised, Sad. Nothing in the bubble would ever show them: when a hearing fails, for example, the panel is open and covers the bubble. They stay in the design only, so the app carries no unused art.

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

### Step 8. On the phone
- **Does:** the list below, and the limits of 4.5 before and after. **Needs the phone and the owner's OK**; no model is needed for the measuring.
- **List:** three edges, resting and waking; turning the phone; large display size and large text; three buttons and gestures; dark and light app; drag to Hide while it works; panel opening and closing; a phone job from start to Done; a question; voice muted while it works; a screenshot without the pear in it; animations off; TalkBack.

- **Done so far (debug build, Android 14, gestures):** dragged from each edge to the next, resting and waking at the right and at the bottom, over Hide and away again, no second hello after an update. At rest 0 frames in 15 s; while it is dragged about 1 frame in 100 is late.
- **Still to do:** the rest of the list, and the processor time of a minute's work against the old bubble.

### Step 9. The same face in the chat
- **Does:** where the assistant speaks, the pear takes the mark's place: the panel's header, the Done note, the reply's menu, the welcome and the set-up of the chat. The mark stays where it stands for the app: editor, about, providers.
- **First:** its own HTML design, because at 24 dp only the head fits, and the owner's yes. The bubble does not wait for it.

### Step 10. Docs and release
- **Does:** `voice-and-phone-control.md`, `architecture.md`, `design-and-navigation.md`, `roadmap.md`, the bubble in `Assistant Phone Cursor.html`, the changelog. What of this plan stays true moves there, and this file goes.
- **Checked by:** the release build on a phone, because it is shrunk and the debug build is not. Publishing only on the owner's word.

## 6. What stays open

- **Listening** will rarely be seen: the panel covers the bubble while it listens. It shows in a live voice talk while iCode works on the phone.
- The see-through corners of the pear's 64 dp square take touches, as those of the round bubble did.
- Everything is tried on one phone. Other makers' phones stay unproven, as `roadmap.md` says today.

## 7. What the owner decided

1. The **blue** body, not the violet one.
2. **64 dp**.
3. The two new looks: **Tucked, bottom** and the **five keys**.
4. The tap of **4.3**.
5. Two specks are gone from the drawing: a white one at the right arm, a pale line at the foot of the leaf. Nothing else in it changed.
