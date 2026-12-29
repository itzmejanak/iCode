# Phone control engine: the steps

Status: **Phase 1 done, but not tried with a real Claude key. Phase 2 done, Phase 3 begun.** The why and the design are in [phone-control-engine.md](phone-control-engine.md); W, D, N and C numbers below are its problem numbers. This file is only the work list, and goes away in step 6.3.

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

### 3.1 The same control, wherever it moved (W6)

- **Does:** a control is known by Android's own identity and confirmed by what it is (kind, name, id), not by its position. Gone: searched once; exactly one match, or refused.
- **Files:** new `domain/phone/PhoneTarget.kt` (rules), `data/phone/PhoneTargets.kt`. Changed `AndroidPhoneControl.kt`, `PhoneActionBatch.kt`. The position rule goes from `PhoneBatchGuards.kt`.
- **Needs:** 2.5.
- **Checked by:** tests: moved far, recycled for another row, two of the same name, gone.

### 3.2 In view before it is touched (W3)

- **Does:** brings the control into view and waits until it is there. An old position is never used. Covered by a bar: scrolled clear of it, or refused.
- **Files:** `PhoneTargets.kt`; `liveBounds` and `readBounds` go from `PhoneNodeActions.kt`.
- **Needs:** 3.1.
- **Checked by:** tests: empty rectangle, half out of view, covered.

### 3.3 The keyboard proven to be this field's (W2, W5)

- **Does:** before typing or clearing by keyboard, the focused control is the target, **and** the connection is new since it got focus or holds the same text as the target. Otherwise nothing is typed or erased.
- **Files:** `PhoneImeBridge.kt` (298 lines, so its terminal part moves to `PhoneTerminalTyping.kt`), `PhoneInput.kt`.
- **Needs:** 3.1.
- **Checked by:** tests: the last field's connection still there, focus moved in between, clearing refused without proof.

### 3.4 One way to type, chosen once (W1, W4, D5)

- **Does:** a field that accepts its text directly gets it directly, `<textarea>` included. The keyboard is for rich editors and terminals. After a way that may have written something, no second way is tried. Below Android 13, where iCode has no keyboard connection, pasting stands in for it, with the same proof.
- **Files:** `PhoneInput.kt`; `PhoneInputStrategyCache.kt` **deleted**, its text comparison moves to `domain/phone/`.
- **Needs:** 3.2, 3.3. Measured: every `<textarea>` hears a text that is set directly, a rich editor does not. Still to find: how Chrome tells the two apart.
- **Checked by:** `PhoneInputMatchingTest` moved over, new tests for each kind of field.

### 3.5 Every field read again at the end (W7)

- **Does:** after the last step, each field written is read once more. One that no longer holds its text is named in the answer, not reported as "ok".
- **Files:** `PhoneActionBatch.kt`.
- **Needs:** 3.4.
- **Checked by:** a test where a later step spoils an earlier field.

### 3.6 A scroll never reloads the page (D8)

- **Does:** at the end of what can be scrolled, iCode says so instead of pulling further. A web page is scrolled by Android's scroll action where it offers one, which cannot pull to refresh.
- **Files:** `AndroidPhoneControl.kt` `swipe`, `PhoneNodeActions.kt`, `PhoneActionBatch.kt`.
- **Needs:** 3.1.
- **Checked by:** a test of the rule; on the phone, scrolling up at the top of a half-filled form.

### 3.7 On the phone (asks the owner)

- **Checked by:** **no wrong-field write in 50 rounds**, next to the numbers of 2.5. Terminals (#53), the hidden keyboard (#60) and the keyboard session (#58) still work.

## Phase 4: the phone reports, one engine

### 4.1 The phone's own reports (D2)

- **Does:** iCode hears which control got text or focus, without the 100 ms delay. Only while a turn acts; the user's own typing is dropped unread. Switched on live, which 2.4 showed to be safe.
- **Files:** new `domain/phone/PhoneReport.kt`, `data/phone/PhoneReports.kt`. Changed `PhoneService.kt` (296 lines, so its overlay interfaces move to their own file), both `phone_service.xml`.
- **Needs:** 3.7.
- **Checked by:** tests: right control, wrong control, outside a turn.

### 4.2 Waiting ends on proof (D1)

- **Does:** each act waits for its own proof, with a limit, instead of for silence. A text that was set directly is proven by reading the field, because the phone does not report it (2.4). No report and no change on a second look: "not confirmed", said plainly.
- **Files:** `PhoneSettler.kt`, `PhoneNodeActions.kt`, and `PhoneControlResult.kt`: the result type we have gets "not confirmed" and "no effect". No second type.
- **Needs:** 4.1.
- **Checked by:** tests with a hand-moved clock: early, late, never.

### 4.3 Numbers that stay

- **Does:** a control keeps its number for as long as it exists. A list row reused for another entry counts as a new control.
- **Files:** new `domain/phone/PhoneNumbers.kt`. Changed `PhoneTree.kt`, `PhoneReading.kt` (299 lines, so numbering moves out).
- **Needs:** 3.1. Must come before 4.5: until then, an old number could point at another control.
- **Checked by:** tests: scrolled, inserted above, recycled row, another app and back.

### 4.4 The engine, for batches

- **Does:** find, bring into view, act, prove, next. `phone_fill` and `phone_actions` run on it. What iCode refuses to touch is checked at **every step, on the screen as it is then**, because a batch now goes on when a window opens.
- **Files:** new `domain/phone/PhoneGoal.kt`, `data/phone/PhoneEngine.kt`. **Deleted** `PhoneActionBatch.kt`, `PhoneBatchGuards.kt`.
- **Needs:** 4.2, 4.3.
- **Checked by:** tests, among them: a permission dialog appears mid-batch and is not touched.

### 4.5 The engine, for single acts (D3, D4)

- **Does:** tap, type, scroll, keys and points are batches of one. A changed screen no longer refuses an act whose target is still there. Tab moves the focus by itself where Android allows it, and says so where it does not.
- **Files:** `AndroidPhoneControl.kt` and `PhoneControl.kt` shrink; the position rules go from `PhoneSnapshotObserver.kt`. The stand-ins in three test files follow.
- **Needs:** 4.4.
- **Checked by:** each existing phone tool test still passes, unless this plan changes its rule; those are listed for the owner.

### 4.6 An unchanged screen is said, not sent again

- **Does:** "same as screen 12" instead of the whole list, only while screen 12 is still whole in the chat.
- **Files:** `PhoneScreens.kt`, `EngineHistory.kt`.
- **Needs:** 4.3.
- **Checked by:** a test where screen 12 was shortened: the screen is then sent in full.

### 4.7 On the phone (asks the owner)

- **Checked by:** **no false "done"**, each act faster than in 2.5, and the same result one by one and as a batch.

## Phase 5: the tools

Old and new tools exist side by side until 5.7; only the debug build can choose.

### 5.1 Permissions first

- **Does:** today permissions are found by a tool's **name**. A new name would pass a "Never" setting, and uninstalling would no longer always ask. So: an unknown phone tool is refused, a call with several steps follows the strictest of them, and each app it opens is asked about with today's question. Ending up in an app nobody was asked about stops the call.
- **Files:** `PhoneCapabilities.kt`, `AssistantGate.kt`, `AssistantStep.kt`.
- **Needs:** 4.5.
- **Checked by:** tests for every permission group at Never, Confirm and Free, with old and new names.

### 5.2 What is below the fold (N3)

- **Does:** lists the fields and buttons the app already reports further down, marked as below. Acting on one brings it into view.
- **Files:** `PhoneReading.kt` split, `PhoneTree.kt`, `PhoneScreen.kt`.
- **Needs:** 4.4.
- **Checked by:** tests, and how much longer a screen becomes, measured.

### 5.3 Words, choices and waiting (N4, N5, N6)

- **Does:** new steps: a target by its words, choose an option, open, wait until something appears. "Tap Search, type, open the result" becomes one call. The time limit counts from the last proven step.
- **Files:** `PhoneTarget.kt`, `PhoneGoal.kt`, `PhoneEngine.kt`.
- **Needs:** 5.1, 5.2.
- **Checked by:** tests: none, one and two matches; a drop-down; a wait that ends and one that does not.

### 5.4 iCode's own clipboard (C3, C4)

- **Does:** *copy* keeps a control's full text under a name, *paste* puts it in a field. In memory only, gone with the turn, never from a password field, never logged.
- **Files:** new `data/phone/PhoneCarry.kt`; `PhoneGoal.kt`, `PhoneEngine.kt`.
- **Needs:** 5.3.
- **Checked by:** tests: long text exact, password refused, empty after the turn, the user's clipboard untouched.

### 5.5 The phone's clipboard (C1, C2)

- **Does:** undo is offered only for what was really saved. Reading while in another app goes through the short window of 2.3, if that worked; it asks first, as today.
- **Files:** `PhoneClipboard.kt`, `PhoneClipboardTool.kt`, `PhoneControlResult.kt`.
- **Needs:** 2.5.
- **Checked by:** tests: undo after a write in another app.

### 5.6 The new tools (N1)

- **Does:** `phone_see`, `phone_act`, `phone_open` and `phone_apps`. Every one that acts returns the screen after it.
- **Files:** new `PhoneSeeTool.kt`, `PhoneActTool.kt`, `PhoneOpenTool.kt`, `PhoneAppsTool.kt`, and a debug switch between old and new.
- **Needs:** 5.1–5.5.
- **Checked by:** tests: everything the old tools can do has a place in the new ones, field by field.

### 5.7 Old against new, on the phone (asks the owner)

- **Does:** the same jobs with the old and the new tools, by the same models, one of them small.
- **Needs:** 5.6, a model set up in iCode debug, and the owner's OK: it spends that model's tokens.
- **Checked by:** fewer calls, no more mistakes, not slower. If the small model does worse, `phone_act` is split into small tools and measured again.

### 5.8 The old tools go

- **Does:** deletes what 5.7 beat. Old chats still read correctly. The words for a tool, kept in two lists today, become one.
- **Files:** **deleted** `PhoneTools.kt`, `PhoneBatchTools.kt` and the replaced parts of `PhoneInternalTools.kt`. Changed every place that knows an old name: `AssistantInstructions.kt`, `AssistantTools.kt`, `AssistantTurns.kt`, `domain/AssistantSteps.kt`, `PhoneSummaries.kt`, `PhonePanelStyle.kt`, `AgentEventParser.kt`, `AgentExecutionPolicy.kt`.
- **Needs:** 5.7.
- **Checked by:** a search finds old names only in the list for old chats; a saved chat with them opens and continues.

### 5.9 One setup tool

- **Does:** the 18 setup tools become `icode_setup`. It only passes a call on to the tool behind it, so each keeps its own code, approval and limits.
- **Files:** new `data/capabilities/SetupTool.kt`. Changed `BackendCapability.kt`, `AssistantGate.kt`.
- **Needs:** 5.1.
- **Checked by:** tests: each of the 18 asks exactly as before; 38 tools offered in a workspace instead of 70.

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
