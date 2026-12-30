# Phone control engine: the steps

Status: **Phase 1 done, but not tried with a real Claude key. Phase 2 done. Phase 3 built; 3.7 is half done. Phase 4 done. Phase 5 built; the debug build uses the new phone tools, a release still the old ones (5.8).** The why and the design are in [phone-control-engine.md](phone-control-engine.md); W, D, N and C numbers below are its problem numbers. This file is only the work list, and goes away in step 6.3.

## Every step

1. A test that fails first, wherever a test can show the problem.
2. Only the files the step names. Something else found on the way is written down, not fixed on the side.
3. Checked by its own tests, then all tests, lint, both guards and a debug build.
4. Shown to the owner: what changed, the real output, and what was not checked.
5. After the owner's word: one local commit, then the next step.

Going back is undoing one commit. An old path is deleted only in the step that names it, after its replacement passed.

**The owner is asked first** for: every run on the phone, every run that spends a model's tokens, anything the user would see differently (its HTML design comes first), and anything on GitHub.

## Phase 1: the loop

Built and tested. Left over: one real chat with a Claude key, if the owner has one.

## Phase 2: proof

Nothing in the app itself changes. Everything new is in the debug build only (`app/src/debug/java/dev/icode/mobile/bench/`).

### 2.1 The test page (built)

- **Does:** a local web page with the cases of #92: text boxes that grow, fields with the same name, a drop-down, a rich editor, a bar over the bottom, late content, a field that keeps its own copy of its text as React does. The page itself tells iCode what every field received. So the judge is not the code being tested.
- **Files:** new `app/src/debug/assets/phone-proof.html`, `PhoneProofServer.kt`, `PhoneProofScore.kt` (the counting), and their tests in `app/src/testDebug/`.
- **Needs:** nothing.
- **Checked by:** tests of the counting: text in the wrong field, "done" without a result, refused though the field was there, text the page shows but never heard of. Every case worked by hand-like input in the computer's Chrome, the same version as the phone's.
- **Cases:** single lines, which worked in #92 and should pass today; six growing boxes under a bar; text and choices with two fields of the same name; an issue form; drop-downs; a page that comes late and moves.

### 2.2 The runner (built, not yet run on a phone)

- **Does:** starts the runs from the computer inside the normal iCode debug app. No test install, so nothing is uninstalled or wiped. It uses the same parts as the app, **with** the "screen changed" check; the benchmark we have leaves that check out, so it could never show #93. Every text is different, so a wrong field is certain. Each job runs one by one and as a batch, on the page and on a small native screen with a recycled list.
- **Files:** new `PhoneProofRunner.kt`, `PhoneProofJobs.kt` (what is done, and how a model would ask for it), `PhoneProofReports.kt` (what the pages say, taken out of the server so the native screen speaks the same way), `PhoneProofReceiver.kt`, `PhoneProofScreen.kt`, `app/src/debug/AndroidManifest.xml`, and tests. Only the computer's shell may start it; how is written at `PhoneProofReceiver`.
- **Needs:** 2.1.
- **Stops by itself** when phone control goes off, the screen is locked, another app comes to the front, or the user takes the phone.
- **Checked by:** tests on a pretend phone that makes the mistakes of #92 and #93: text in another field, a refusal that goes away, one that stays, a batch that stops halfway. The release manifest does not contain it; debug build.

### 2.3 Two trials (done)

- **Does:** (a) an iCode window takes the focus for a moment and reads the clipboard: does it work, and does it close the app's menus? (b) which text and focus events the phone sends, and whether switching them on while the service runs disturbs the keyboard (#58).
- **Files:** new `PhoneTrials.kt`, which goes with 3.4, its last question. `PhoneService.kt` lets one listener hear its events, because nothing else can; 4.1 needs the same place. Test text only; it is compared, never logged. The user's own clipboard is read first, kept in memory and put back.
- **Needs:** 2.2.
- **Checked by:** debug build. The answers come in 2.4.

### 2.4 On the phone (done)

- **Does:** updates iCode debug, keeping its data. The owner turns on Phone Control for it. Then the two trials and the jobs. The phone cannot be used meanwhile.
- **Fewer rounds than planned:** 24 runs, not 50 rounds. The faults come every time, and one round took 12 minutes. The 50 rounds are for 3.7, where a rare fault would count.
- **Changed on the way:** the page stays in one tab, as each run had opened its own; it goes quiet when the runs end; each choice of a field is written down, so that a wrong one of the runner's would show.
- **Needs:** 2.1–2.3 and the owner's OK.
- **Checked by:** #92 seen on the phone, with its cause, W1 to W7, from the page's own record.

### 2.5 Today's numbers (done: section 8 of the design)

- **Does:** writes down wrong-field writes, false "done", false refusals, time and calls for each job, and both trial answers. Corrects this plan where the phone says otherwise.
- **Files:** `docs/phone-control-engine.md`, this file.
- **Checked by:** if #92 does **not** show up, the work stops here and the owner is told. Nothing is "fixed" that was not seen.

## Phase 3: the right field

### 3.0 Read what Chrome says (D6, D7; built and measured)

- **Does:** a finished page no longer counts as loading, and fields, choices and checkboxes carry their names. Found in 2.4. First, because 3.1 confirms a control by its name.
- **Files:** `PhoneTree.kt`, `PhoneReading.kt`, `PhoneWeb.kt`, one field more in `PhoneScreen.kt`, new `PhoneWebReadingTest.kt`.
- **Needs:** 2.5, so that the numbers before it are the old ones.
- **Checked by:** tests from what the phone handed over; the same jobs on the phone, next to 2.5.

### 3.1 The same control, wherever it moved (W6, D3; built)

- **Does:** a control is known by Android's own identity and confirmed by what it is (kind, name, id), not by its position. Before each step the screen is read again, which takes 25 ms. Gone: searched by what it was, exactly one match, or refused. A window that came or went refuses only what is behind it.
- **Files:** new `domain/phone/PhoneTarget.kt` (rules), `data/phone/PhoneTargets.kt`. The position rules are gone from `PhoneBatchGuards.kt` and `PhoneSnapshotObserver.kt`.
- **Checked by:** `PhoneTargetTest`: moved far, handed to another row, two of the same name, gone.

### 3.2 In view before it is touched (W3; built)

- **Does:** brings the control into view and waits until it stands still. An old position is never used. A finger goes where nothing lies over the control; covered all over, the control is told to click instead.
- **Files:** `PhoneTargets.kt`; `liveBounds` and `readBounds` are gone.
- **Checked by:** `PhoneTargetTest`: empty rectangle, partly and wholly covered.

### 3.3 The keyboard proven to be this field's (W2, W5; built)

- **Does:** the field itself is asked to take the focus, not the place where it was. Then the connection must be new since, or hold the same text. Otherwise nothing is typed or erased. Where nothing shows what has the focus, text is only added.
- **Files:** `PhoneImeBridge.kt`, `PhoneInput.kt`; terminals moved to `PhoneTerminalTyping.kt`.
- **Checked by:** `PhoneTypingTest`: the last field's connection still there, no focus, another field's text.

### 3.4 One way to type, chosen once (W1, W4, D5; built)

- **Does:** a field that accepts its text directly gets it directly. In a web page that is an `<input>`; a box with several lines gets it by its own proven keyboard connection. **Changed from the plan:** Chrome shows a `<textarea>` and a rich editor exactly alike, and only the keyboard is right for both. It takes about 70 ms. After a way that may have written something, no other is tried.
- **Files:** `PhoneInput.kt`, new `domain/phone/PhoneTyping.kt`; `PhoneInputStrategyCache.kt` deleted.
- **Checked by:** `PhoneTypingTest`, with the cases of the old `PhoneInputMatchingTest`.

### 3.5 Every field read again (W7; built)

- **Does:** each field written is read once more before a button is tapped, and at the end. One that lost its text is named, and nothing is tapped. A value the page tidied (`1000` to `1,000.00`) counts as kept.
- **Files:** new `domain/phone/PhoneKept.kt`, `PhoneActionBatch.kt`. **Done early from 4.4:** filling a form and running steps are one loop, and each step is the same code as the act alone (`PhoneElementActs.kt`).
- **Checked by:** `PhoneKeptTest`.

### 3.6 Taps and scrolls that do no harm (D8, D9; built)

- **Does:** scrolling up where nothing can go further up is not done, and iCode says so. A page's real button, link or box is told to click, so it cannot be missed when the page moves; what may listen to the finger alone is touched. Two touches close together are kept 340 ms apart, and what follows a touch waits until it is a click.
- **Files:** `PhoneNodeActions.kt`, `PhoneElementActs.kt`, `PhoneGestures.kt`, `PhoneSwipes.kt`, `PhoneScrollCapture.kt`.
- **Checked by:** tests of each rule; on the phone, scrolling up in a half-filled form, and the drop-down job.

### 3.7 On the phone

- **Done:** no wrong-field write in 52 runs of the forms that failed, and one round of all jobs with every step right. See section 8 of the design.
- **Not checked yet:** real sites such as Google Forms and GitHub. A terminal (#53) and the hidden keyboard (#60) were checked with 4.2.

## Phase 4: the phone reports, one engine

### 4.1 The phone's own reports (D2; built)

- **Does:** iCode hears which control was pressed, without the 100 ms delay. **Changed from the plan:** only presses, not text or focus, because 3.3 and 3.4 prove a text by reading its field; and asked for as long as Phone Control is on, because switching them on for a turn lost the first one. A press of the user's own is dropped unread.
- **Files:** new `domain/phone/PhoneReport.kt` (rules), `data/phone/PhoneReports.kt`; `PhoneService.kt`, its overlay interfaces now in `PhoneOverlayHost.kt`; both `phone_service.xml`.
- **Checked by:** `PhoneReportTest`: right control, what is in it, a neighbour, the page around, gone. `PhoneReportsTest`: outside an act, another window, never asked for texts.

### 4.2 Waiting ends on proof (D1; built)

- **Does:** a tap waits for its own proof, with a limit, instead of for silence. No report and no change on a second look, or a report from another control: "not confirmed", said plainly. A batch stops there. A scroll in a batch that moved nothing says so. A screen read between two windows is empty (seen in 3.7): it is waited for, not handed over.
- **Files:** `PhoneSettler.kt`, `PhoneElementActs.kt`, `PhoneActionBatch.kt`, `AndroidPhoneControl.kt`, `PhoneControl.kt`, `PhoneControlResult.kt` (`Acted`), and the wording in `PhoneTools.kt` and `PhoneBatchTools.kt`.
- **Checked by:** `PhoneReportTest` with a hand-moved clock: early, late, never; `PhoneToolsTest`; on the phone, the two new jobs `moves` and `silent`.
- **Not covered by a test on the computer** until 4.4: that a batch stops at a step that is not confirmed.

### 4.3 Numbers that stay (built)

- **Does:** a control keeps its number for as long as it exists: scrolled away and back, another app and back, drawn anew by its page. A list row reused for another entry counts as a new control. No number is ever given to a second control while Phone Control is on, so an old one points at the same control or at none.
- **Files:** new `domain/phone/PhoneNumbers.kt`, asked in `PhoneTree.kt`, kept in `PhoneService.kt`; what the model is told, in `PhoneTools.kt` and `AssistantInstructions.kt`. `PhoneReading.kt` stays as it is.
- **Checked by:** `PhoneNumbersTest`: inserted above, scrolled, recycled row, drawn anew, two that look alike, another app and back, a moment with nothing to read. On the phone, a round of all jobs: 76 of 76 steps right.
- **To know:** numbers grow during long work, so they are not always in order. The model is told.
- **Gap found and closed with 4.5:** the "Follow" of each row looks the same, so a row reused for another person kept its number. `PhoneRow.kt` now tells look-alikes apart by the words in their row, or by the word before them in a plain form. Where nothing tells them apart, one that moved gets a new number.
- **What stays open:** when only **one** such button is on the screen at a time, as with one post filling it, iCode cannot tell that the next post's "Like" is another one. The model reads the new screen first, so this matters only for a batch that scrolls in between.

### 4.4 and 4.5 The engine, for batches and single acts (built, D3, D4)

Saved together: the single acts and the batch share the same code, so neither half works alone.

- **Does:** every act finds its control on the screen **as it is then**, acts, waits for its proof, and goes on or stops. Tap, type, scroll, points, drag and keys all do so. A changed screen no longer refuses an act whose control is still there. A point of a picture follows the control that was under it; when that control is gone, the tap is refused and does not hit what came there.
- **Two rules of place, no more:** a control has to be on the screen in front, by its number. An act without a control needs the window the model saw, with no dialog before it that the model has not seen.
- **Tab** moves the focus by itself when no field is being typed in, in a page to the page's next control. In a terminal it stays the key, which completes a command.
- **`snapshot_version` is gone** from the tools, the screen and what the models are told. An old chat that still sends one is not refused.
- **Files:** new `domain/phone/PhoneEngine.kt` (the loop, no Android in it), `domain/phone/PhoneRow.kt`, `data/phone/PhoneDone.kt` (an act and its proof), `data/phone/PhoneScreenActs.kt` (acts without a control). `PhoneActionBatch.kt` stays, as the engine's hands on the phone. **Deleted** `PhoneBatchGuards.kt` and the version check in `PhoneSnapshotObserver.kt`.
- **Not built:** `PhoneGoal`. The type of a step says it already.
- **Checked by:** `PhoneEngineTest` with a stand-in phone: a permission dialog on the way is not touched and nothing after it is; a tap that is not confirmed ends the batch; time up; lost text; a stop by the user. This closes the gap left by 4.2. 17 rules of 4.3 to 4.5 were broken on purpose, one after the other: the tests notice all 17, three of them only after a test was added.
- **On the phone:** 76 of 76 steps right. With a short trial that is not kept: an old "Follow" number is refused and nobody is followed; the new one follows the person it stands beside; a drag, a point and Tab reach what they were meant for, in an app and in Chrome. The first Tab took 2,258 ms through Shizuku and takes 98 ms now. A row that jumps away under the finger: "not confirmed: the phone reported the press on “First row” instead".
- **Not tried on the phone:** pinch; a point whose control is gone; a permission dialog in the middle of a batch.

**Tests whose rule changed on purpose:**

| Test | Rule before | Rule now |
|---|---|---|
| `PhoneToolsTest`, `phone_foreground …` | An old `snapshot_version` refuses the act | No tool asks for one; one that is sent is ignored |
| `PhoneToolsTest`, `snapshot_version is forwarded …` | Scroll, drag, pinch and key pass it on | Removed |
| `PhoneToolsTest`, `a refusal is pictured again …` | Refused for an old version | Refused because what was at that point is gone |
| `PhoneSnapshotObserverTest`, `PhoneReading includes snapshot version` | The screen shows "· v42" | Removed |
| `PhoneArchitectureIntegrationTest`, `… routing invariants` | Models are told of `snapshot_version` | They must not be |

### 4.6 An unchanged screen is said, not sent again (built)

- **Does:** within a turn the model gets "The screen is the same as screen 12." instead of the whole list, when nothing on it changed. Notes and pictures around it still go along. Asked for once more after that, the screen is sent whole. The user's chat keeps every screen as it was read.
- **Decided where the message is put together,** not by the phone tool as planned: only there it is sure that screen 12 is still whole in what is sent. The two newest whole screens are never shortened, and such a line does not count as one. After a lost connection the turn goes on from the saved chat, where it holds as well.
- **Coding agents** always get the whole screen: iCode does not know what they still remember.
- **Files:** `EngineHistory.kt`, `NativeAssistantEngine.kt`, `PhonePromptCompactor.kt`.
- **Checked by:** `EngineHistoryTest`: said, changed, another tool's text, shortened, said eight times in a row, asked for once more. `AnthropicTurnTest`: a whole turn of four taps sends the screen once. 5 rules broken on purpose, all 5 noticed.
- **Not checked:** what it saves in real use, and how a small model takes the line. Both need a run with a model.

### 4.7 On the phone (done)

- **All jobs, one round:** 76 of 76 steps right, no false "done", one by one and as a batch alike.
- **A real site:** iCode's public issue list on GitHub in Chrome. Two texts landed in the search box and in no other field, a batch as well; nothing was sent. On another page the box's old number was refused and nothing was typed. Back on the list it had its number and its text again.
- **Found there and fixed:** a batch that writes twice in one field said it "did not keep the text", as the first text was gone. Only the last text of a field is looked for now (`PhoneKept.kt`).
- **"Each act faster than in 2.5" is met by 15 of the 16 runs.** Android's own list as a batch takes 4.3 to 4.5 s against 4.2 s: most of it is scrolling.
- **Left open:** a Google Form, which needs a link from the owner; GitHub's own "new issue" form, where #92 was seen, as it needs the owner's account. #92 stays open until one of them is tried.

## Phase 5: the tools

Old and new tools exist side by side until 5.8; only the debug build can choose, and uses the new ones since 5.9.

### 5.1 Permissions first (done)

- **Was:** permissions were found by a tool's name and by arguments the tool may not even read, in two places. `phone_open` with a link and `resolve_only` opened the link without the question. A launch with both a Settings page and an app asked about the app and opened Settings. An act before any screen was read asked nobody.
- **Does:** `PhoneNeeds` alone says what a call needs, from what the call will do, for the old names and the new ones. A phone tool without a group is refused. A call with several steps follows the strictest of them. Each app it opens is asked about with today's question. Coming to an app nobody was asked about stops a batch there. Install, uninstall and force-stop always ask, whatever the tool is called.
- **Files:** new `domain/phone/PhoneNeeds.kt`; `PhoneCapabilities.kt`, `AssistantGate.kt`, `AssistantStep.kt`, `PhoneInternalTools.kt`; for stopping a batch `PhoneEngine.kt`, `PhoneActionBatch.kt`, `PhoneBatchTools.kt`; for the app in front `PhoneService.kt`, `PhoneControl.kt`.
- **Checked by:** `PhoneNeedsTest`: each of the 12 groups at Never, Confirm, Notify and Free, with old and new names. `AssistantGateTest`: two apps in one call, one denied, allowed once and for the chat. 16 rules broken on purpose, all 16 noticed.
- **Not checked:** on the phone, two questions one after the other: no tool opens two apps in one call before 5.6.

### 5.2 What is below the fold (done, N3)

- **Does:** the fields, choices and buttons the app already reports further down are listed after the screen, with the words before each. An act on one brings it into view. What has scrolled off the top is still known by its number, though not listed again.
- **How:** all the app reports beyond the part in view is read like the rest and numbered with it. So a control is told from its look-alikes by the same words wherever the page is scrolled.
- **Files:** `PhoneReading.kt` split into `PhoneReading.kt` and `PhoneElements.kt`; new `PhoneBeyond.kt`; `PhoneScreen.kt`, `PhoneNumbers.kt`, `PhoneTree.kt`, `PhoneTargets.kt`, `PhoneSummaries.kt`; the proof runner (`PhoneProofJobs.kt`) uses the list as a model would.
- **Checked by:** `PhoneBeyondTest`; 12 rules broken on purpose, all 12 noticed. On the phone the long form of #92 takes 2 calls instead of 4 or 5, 18 of 18 texts right; all jobs 76 of 76 steps right, as fast as before.
- **How much longer a screen becomes:** 11 and 32% on the two test pages with something below, nothing on the others. At most 40 elements are listed, the rest is counted.
- **Found there and fixed:** Chrome holds a field to be in view when a sliver of it lies under Android's own bar, and then does not move it. The page is scrolled once towards it.
- **Limit:** only what the app reports. Android's recycling lists (Settings, most chats) and Compose report nothing further down.

### 5.3 Words, choices and waiting (done, N4, N5, N6)

- **Does:** new steps for a batch: a control told by the words it says, *choose* an option, *open* an app, a link or a page of Settings, *until* some words are on the screen. "Tap Search, type, open the result" becomes one call. No tool offers them yet; that comes with `phone_act` (5.6).
- **Words:** only the one control that says just these words is meant. None or several: nothing is touched, and the answer names what comes near, with its number. The control tapped just before is never pressed again by its words. A field is also known by the question before it.
- **Choose:** opens the list, looks for the option in what opened alone, goes through a long list to its end and back, then reads what the control says now.
- **Asked first:** a control or an option that another app shows is not touched unless that app was asked about, as with a key that leads elsewhere.
- **Time:** 12 s since the last proven step, 45 s in all.
- **Files:** `PhoneBatch.kt` (the steps), `PhoneEngine.kt`, new `PhoneWords.kt` (which control some words mean) and `PhoneFinder.kt` (looks and waits), `PhoneActionBatch.kt`, `AndroidPhoneControl.kt`; `PhoneNumbers.kt`: a drop-down keeps its number while its list lies over it.
- **Checked by:** `PhoneWordsTest`, `PhoneEngineTest`, `PhoneNumbersTest`; 23 rules broken on purpose, all 23 noticed. On the phone, on the proof pages: 5 steps on a page that comes late in 2.3 to 2.5 s, two drop-downs, a box and a button in 3.4 to 4.0 s, Chrome called to the front and an option chosen there in 1.6 to 3.8 s, each in one call. The usual jobs: 76 of 76 steps right.
- **A long list:** in one of 120 options the 60th further down took 4.3 s, and one near the start, looked for from there, 9.7 s. A search that runs out of its 12 s says so, and does not say that the option is missing.

### 5.4 iCode's own clipboard (done, C3, C4)

- **Does:** *copy* keeps all a control says under a name, *paste* types it into a field. The answer says how many characters were copied, not what they are. A password is never copied, and a batch that pastes a name nobody copied is refused before anything is touched.
- **How long it lives:** a `PhoneCarry` belongs to whoever runs the batch and is in memory alone. The tools of one turn will own it (5.6), so it is gone with them and no other turn can see it.
- **Files:** new `PhoneCarry.kt` and `PhoneTexts.kt`; `PhoneBatch.kt`, `PhoneEngine.kt`, `PhoneFinder.kt`, `PhoneWords.kt`, `PhoneActionBatch.kt`, `PhoneElementActs.kt`, `PhoneControl.kt`. For what was found on the way: `PhoneInput.kt`, `PhoneTyping.kt`.
- **Found on the way and fixed**, all with long texts in a page:
  - Chrome shows accessibility the first 10,000 bytes of a text and no more. Copying takes the rest from the keyboard connection, which has all of it. Where that cannot be had, nothing is copied and iCode says so.
  - A long text shows up to half a second late. iCode took what the field showed before for its content, and then said that the right text was lost.
  - Chrome is busy for some three seconds with a text of 1,000 lines. iCode gave up after 2.5 s; it now waits up to 8.
- **Checked by:** `PhoneEngineTest`, `PhoneWordsTest`, `PhoneTypingTest`; 10 rules broken on purpose, all 10 noticed. On the phone, from an app to a page and back: exact with 3 to 22,289 characters, line ends, Devanagari and signs like 👋 in it. The phone's clipboard was not written once while iCode's own test screen was in front; in another app nobody can listen for that.
- **Limit:** below Android 13, a field that takes no text directly still gets it through the phone's clipboard, as before.

### 5.5 The phone's clipboard (done, C1, C2)

- **Does:** with phone control on, iCode reads the clipboard while another app is in front, through a window of its own that has the focus for a moment. It asks first, as before. Undo is offered only for what iCode read just before it wrote over it: after a write in another app there is nothing to undo, and it says so. Before, undo brought back an older text there.
- **Files:** new `PhoneFocusWindow.kt`; `PhoneClipboard.kt`, `PhoneClipboardModel.kt`, `PhoneControlResult.kt`, `PhoneClipboardTool.kt`, `PhoneCapabilities.kt`.
- **Found on the way and fixed:** closing the window from inside Android's own call that tells of the focus brings the app down. It now closes in the message after it.
- **Checked by:** `PhoneClipboardTest`, `PhoneControlRouterTest`; 4 rules broken on purpose, all 4 noticed. On the phone, over Chrome with a list open: 6 of 6 reads exact in 0.11 to 0.29 s, and the list stayed open. An empty clipboard is told as empty, checked against a read with iCode in front.
- **Limit:** without phone control Android gives the clipboard only to the app in front, so a read elsewhere is still refused.

### 5.6 The new tools (done, N1)

- **Does:** `phone_see`, `phone_act`, `phone_open` and `phone_apps`, beside the five that stay: nine tools instead of 24. The three that act return the screen after it. Everybody still gets the old ones; only the debug build can switch, from the computer, until iCode is closed.
- **`phone_act`:** all steps of 5.2 to 5.5 in one list, up to 26 (a form of 25 fields and its button). What a single tool could do and a step could not is a step now: a slider, a point of the picture, drag, pinch, typing without naming a field, a scroll that tells what goes by.
- **Refused before anything is touched:** a step with both a number and words, or with both a control and a point; a point of the picture after a step that moves the screen.
- **Permissions:** asked by the call, not by the tool. Looking up apps with `phone_apps` changes nothing, so it is not asked about and works in Plan and Ask mode too. The app the user is asked about is the one that opens.
- **Files:** new `PhoneSeeTool.kt`, `PhoneActTool.kt`, `PhoneActSteps.kt` (reads what the model wrote), `PhoneOpenTool.kt`, `PhoneAppsTool.kt`, `PhoneHandOverTool.kt`, `PhoneActing.kt` (what every acting tool shares, the old ones too), `PhoneToolSet.kt`, `PhoneInstructions.kt`, and `PhoneToolChoice.kt` once for debug and once for release. Changed: the engine and its phone side, `AssistantEngine.kt`, `AssistantGate.kt`, `AssistantTools.kt`, `PhoneNeeds.kt`, `PhoneSummaries.kt`, `PhoneIntentLauncher.kt`, and the places that know a tool by its name.
- **Found on the way and fixed:**
  - A link or a file given together with an app's name or one of its activities went to whichever app Android chose. It goes to that app now.
  - Words in the first step of a call were given up after 0.7 s, also on a page that said it was still loading. There they are waited for now.
- **Size:** the nine tools take 12,744 characters as a model gets them, the 24 took 18,571; with their instructions 14,357 against 21,192.
- **Checked by:** `PhoneToolSetTest` (every field of the old tools has a place in the new ones or a reason why not), `PhoneArchitectureIntegrationTest`, `PhoneNeedsTest`, `AssistantGateTest`, `PhoneEngineTest`; 29 rules broken on purpose, all 29 noticed. On the phone, on the proof pages: 76 of 76 steps right with either set, with 78 calls in 38.9 s (new) and 38.1 s (old). These jobs give both the same steps, so they show no saving. What only the new ones can do, each in one call: a drop-down, a box, a slider and a button on a page nobody had read in 2.3 s; a form over two screens in 2.7 s.
- **Not checked:** what a model does with them. That is 5.7. Pinch and opening a link in a named app were not tried on the phone; for the link only which app it would go to was.

### 5.7 Old against new, on the phone (three rounds with one model done; a small model is still to come)

- **Does:** the same jobs with the old and the new tools, by the same models, one of them small.
- **How:** the model the user's chats go to in iCode debug is asked in plain words to fill in a test screen, once with each set of tools, and the page itself says what became of it. Counted for each: requests, calls, refusals, tokens, time, how long the first answer took, and how much of it was iCode's.
- **Files:** new `PhoneModelRunner.kt` and `PhoneAgentModel.kt`, changed `PhoneProofReceiver.kt`, all in the debug build alone; `execution` in `AndroidICodeGateway.kt` is `internal` for it. `--es model name` says which model there is, `--es model ask` starts a round.
- **Which model:** the chosen coding agent's (LarpCode, OpenCode), asked by its own program over the same local link as a chat, or else one of the assistant's own.
- **What the model never gets:** any screen but the test's (another one in front ends the job before it is read), pictures, and the tools that leave the screen: opening apps, notifications, media, clipboard, settings. What a coding agent asks to do by itself is refused.
- **What is left behind:** nothing. The agent's chat is the job's own, in an empty folder; both are deleted, and the chat is looked for until it is gone. The agent's link to iCode is put back as it was. An agent with saved approvals is not asked, because asking would delete them.
- **Limits:** 30 requests and 4 minutes a job; 300,000 tokens a round unless told otherwise, counted at the end of each request, so the last one can go a little over. At a free model's limit LarpCode goes on by itself from another internet address; the round stops there. It can stop for the same reason when LarpCode's network has only just started.
- **Needs:** 5.6, a model set up in iCode debug, and the owner's OK for each round: it spends that model's tokens.
- **Checked:** `PhoneProofRunnerTest` and `PhoneAgentModelTest` with a pretend model and a pretend agent; 29 rules broken on purpose, all noticed. On the phone: no chat of the test is left in LarpCode, and its link and choices are as they were.
- **Three rounds,** 30 December 2026, LarpCode with `opencode/muse-ember-1.1-free`, effort max, each job once with each set, the third with the new tools alone:

| Job | Tools | Right | Requests | Calls | Refused | Tokens | Time | First answer after | iCode's part |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| late (a second page that loads slowly) | old | 4 of 4 | 6 | 5 | 0 | 94,407 | not comparable | not measured | 3.0 s |
| late | new | 4 of 4 | 3 | 2 | 0 | 38,732 | 15.1 s | not measured | 2.3 s |
| growing (fields that grow and move) | new | 6 of 6 | 3 | 2 | 0 | 40,821 | 14.2 s | 3.6 s | 2.4 s |
| growing | old | 6 of 6 | 6 | 5 | 0 | 98,791 | 26.0 s | 7.4 s | 3.0 s |
| choices (drop-downs, a box) | new | 4 of 4 | 4 | 3 | 1 | 52,510 | 17.8 s | 4.6 s | 3.5 s |
| choices | old | 4 of 4 | 10 | 9 | 0 | 148,806 | 31.6 s | 4.7 s | 6.1 s |
| form (texts, a switch, a drop-down) | old | 6 of 6 | 11 | 10 | 0 | 175,013 | 35.8 s | 3.3 s | 5.2 s |
| form | new | 6 of 6 | 3 | 2 | 0 | 40,589 | 16.5 s | 3.9 s | 2.3 s |
| people (a long list, a button each) | new | 2 of 3, cut off | 3 | 3 | 0 | 39,348 | cut off | 2.8 s | 1.8 s |
| choices, after the two fixes below | new | 4 of 4 | 3 | 2 | 0 | 38,782 | 14.3 s | 3.8 s | 3.5 s |
| people, after the two fixes below | new | 3 of 3 | 4 | 3 | 0 | 52,019 | 13.1 s | 3.1 s | 1.7 s |

- **What it says so far:** over the four jobs done with both sets, each was right in all 20 things. The new tools took 9 calls for 29 and a third of the tokens (172,652 for 517,017), and about half the time in the three jobs whose times can be compared (48 s for 93 s).
- **What it does not say yet:** each job was done once with each set, by one model at its highest effort. "people" was cut off by the token limit of the second round (456,266 used, 450,000 allowed) while the model was still at it, and was not done with the old tools.
- **The time of the first job** says nothing: the provider refused it with "Free usage limit reached" (429), and LarpCode changed its address and went on, which the runner did not stop then. It does since. One start after that ended within 4 s for one of the two reasons above, which one is not known. The second round had no retry.
- **What it found in the new tools, both fixed since:**
  1. A `choose` step with neither `element` nor `find` was refused. The model wrote one, and needed a call more. Now the option alone is enough: it is looked for in the list that the tap before opened, else in what is in front. With no list open it is refused within about a second and says how to open one. An option that is on already is not tapped again. Two that say the same are told by number, never guessed.
  2. In a long list the model scrolled past Person 20 and had to go back. Now `scroll` takes `until`: it goes on until those words are in view and stops there, to the end and then back, for 12 s at most.
  - **Files:** `PhoneBatch.kt`, `PhoneEngine.kt`, `PhoneFinder.kt`, `PhoneActs.kt`, `PhoneActSteps.kt`, `PhoneSummaries.kt`; `PhoneProofReceiver.kt` can run one set of tools alone (`--es only few`).
  - **Checked by:** `PhoneEngineTest`, `PhoneToolSetTest`; 20 rules broken on purpose, all noticed. On the phone without a model: Person 20 from the top in 0.8 s, Person 3 from Person 20 with the wrong direction given in 4.2 s, a name that is not in the list told after 3.2 s; "Nepal" by a tap and the option alone in 1.1 s, "Norway" by the option alone in a list opened by an earlier call in 0.4 s.
- **The third round,** after the fixes, used 90,801 of the 150,000 tokens allowed, with no refusal and no retry. In "choices" the model named the control in each `choose`, so the option alone was not needed there. In "people" it reached Person 20 without going back; the record keeps the number of steps, not what they said, so it does not show whether `until` did that.
- **For the next round:** a model with a key of its own. The shared free one is at its limit too soon, and its times say little.
- **Decides:** fewer calls, no more mistakes, not slower. If the small model does worse, `phone_act` is split into small tools and measured again.
- **Not measured by it:** the acts by picture, and the tools that leave the screen.

### 5.8 The old tools go

- **Before it:** the new tools are the ones in use in the debug build (`PhoneToolChoice.kt` in `app/src/debug`), so that the owner can try real jobs with them. A release keeps the old ones. The way back is that one line, or `--es tools old` from the computer until iCode is closed.
- **Does:** deletes what 5.7 beat. Old chats still read correctly. The words for a tool, kept in two lists today, become one.
- **Files:** **deleted** `PhoneTools.kt`, `PhoneBatchTools.kt` and the replaced parts of `PhoneInternalTools.kt`. Changed every place that knows an old name: `AssistantInstructions.kt`, `AssistantTools.kt`, `AssistantTurns.kt`, `domain/AssistantSteps.kt`, `PhoneSummaries.kt`, `PhonePanelStyle.kt`, `AgentEventParser.kt`, `AgentExecutionPolicy.kt`.
- **Needs:** 5.7, and 5.9 before it: `phone_capabilities` is not among the nine and moves into the setup tool.
- **Also:** the panel says "opened a link" for every `phone_open`; it opens apps and Settings too.
- **Checked by:** a search finds old names only in the list for old chats; a saved chat with them opens and continues.

### 5.9 One setup tool (built)

- **Does:** the 18 setup tools become `icode_setup`, asked by `area` and `act`. One table in `SetupTool.kt` says which tool does which. It does nothing itself: it names the tool that does the call (`AssistantTool.handsOn`), and the gate asks about that one. So each keeps its own code, approval and limits.
- **An area's list** also tells what its other acts take. Of that, only the names and types of the fields are sent with every message.
- **Plan and Ask** get the lists alone, as before.
- **The chat's words stay:** it says "listed the MCP servers", not "looked at iCode's settings". A call keeps which tool did it (`AssistantCall.doneBy`); chats saved before open as they did.
- **`phone_capabilities`** is the area `phone` when the new phone tools are on. With the old ones it stays among them.
- **Found on the way and fixed:** a coding agent's open session got new tools and lost old ones, but kept one whose fields had changed. From Plan to Code it would not have been offered the acts that change. Now such a tool is given out anew.
- **Files:** new `data/capabilities/SetupTool.kt`. Changed `BackendCapability.kt`, `AssistantGate.kt`, and more than planned: `AssistantEngine.kt` (`handsOn`); `AssistantSteps.kt`, `AssistantChatCodec.kt`, `EngineHistory.kt`, `AgentEventParser.kt` and four places of the UI that only read the tool's name (who did it); `AgentMcpBridge.kt` (the open session); `AssistantToolbox.kt`, `PhoneInternalTools.kt` (the area `phone`); `AssistantInstructions.kt` and the seven files of the tools whose sentences named an old one.
- **Needs:** 5.1.
- **Measured** on the phone, with what the owner has set up there. Characters are the names, descriptions and fields a model gets:

| Chat | Phone tools | Tools before | Now | Characters before | Now |
| --- | --- | --- | --- | --- | --- |
| in a workspace | old | 68 | 51 | 45,705 | 34,930 |
| in a workspace | new | 56 | 38 | 41,259 | 30,161 |
| in none | old | 52 | 39 | 38,018 | 29,430 |
| in none | new | 40 | 26 | 33,572 | 24,661 |

- **What it costs:** to change something the model had to list first anyway. To *add* something it did not; now it may take one call more, to learn what the fields mean.
- **Checked by:** `SetupToolTest`: every tool called directly and through `icode_setup`, in each approval mode, allowed and denied, with the same card, the same record and the same answer. Also what is refused, the lists, Plan mode, a saved chat, and that no text names an old tool. `AgentUnifiedToolsAndQuestionsTest`: the open session. 18 rules broken on purpose, all noticed. On the phone every area's list was read.
- **Not checked:** no real model has used it yet.

## Phase 6: finish

### 6.1 Coding agents (asks the owner)

- **Does:** one real phone job with each agent the owner uses, on the same engine and tools.
- **Files:** the agent tests in `agentd/pkg/` that name old tools.
- **Needs:** 5.8, 5.9.

### 6.2 One benchmark

- **Does:** what the old benchmark still covers alone moves to the new page; then the old one goes.
- **Files:** **deleted** `PhoneAgentBenchmarkDeviceTest.kt`, `PhoneBenchmarkServer.kt`.

### 6.3 Documents

- **Does:** what was built moves to `voice-and-phone-control.md`, `assistant-and-mcp.md` and `architecture.md`, what is still open to `roadmap.md`. Then this file and `phone-control-engine.md` go.

### 6.4 The issues (asks the owner)

- **Does:** #92 and #93 answered with the numbers before and after, then closed.
