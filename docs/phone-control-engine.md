# Phone control engine: one loop that finds, acts and proves

Status: **Phases 1 and 2 done. Phase 3 built and measured; real sites are still to be tried. Phase 4 begun: a tap is proven (4.1, 4.2).** The work, step by step, is in [phone-control-steps.md](phone-control-steps.md). Covers issues #92 (text lands in the wrong field) and #93 (the design behind it). Nothing here changes what a user sees, so no HTML design is needed. If a later step adds something visible, its HTML comes first.

## 1. Goal

1. Text and taps never reach a control other than the one named.
2. "Done" means the phone showed the result, not that the action was sent.
3. A job takes as few trips to the model as it can, and no fixed waiting on the phone.

## 2. What is wrong

Each row was checked in iCode's code at `c9a0aaee`. The platform facts were checked in the source of Android 14 and Chrome 159.0.8154.112, the versions on the test phone (Infinix X6881, 1080×2436, the size named in the issues). What the phone showed in Phase 2 is in section 8.

### Wrong field (#92)

| # | Cause | Where |
|---|---|---|
| W1 | **The unsafe way of typing is chosen where a safe one exists.** Web fields with several lines never use "set the text of this field"; they use the keyboard, which types into whatever has focus. The comment says setting the text fires no page event. That is true for rich editors (`contenteditable`), and false for `<textarea>`: Chrome sends `input` and `change`. | `PhoneInput.kt:97-99`; Chrome `ax_node_object.cc:5307-5317` |
| W2 | **The old field's keyboard connection passes as the new one.** After the tap, iCode asks for a connection of the same app. The previous field's is still there, so it is returned at once. | `PhoneImeBridge.kt:42-57`, `68-77`; `PhoneInput.kt:144-157` |
| W3 | **A field pushed off the screen is tapped where it used to be.** Chrome reports it as visible with an empty rectangle. The position check skips empty rectangles, and the old position is used, where the grown field above now is. | `PhoneBatchGuards.kt:56`; `PhoneNodeActions.kt` `readBounds`, `liveBounds` |
| W4 | **Text is typed again after a miss**, and the first copy stays in the wrong field. For a `<textarea>` the second try is Shizuku, not "set text" as #92 says. | `PhoneInputStrategyCache.kt` `deliver` |
| W5 | **Replacing can erase the wrong field.** The clearing step deletes text through the same unproven connection. Not in the issues; read in code, not seen happening. | `PhoneInput.kt:183-186`, `PhoneImeBridge.kt:86-100` |
| W6 | **A field moved by more than 16–48 px stops the batch**, though it is the same field. | `PhoneBatchGuards.kt:56-61` |
| W7 | **Nothing is read again at the end**, so a later step can spoil a field already reported "ok". | `PhoneActionBatch.kt:80-85` |

### False "done" and false "screen changed" (#93)

| # | Cause | Where |
|---|---|---|
| D1 | A tap on a web page counts as done once the touch is sent; a scroll once it is accepted. A single call adds "the screen did not visibly change"; a step in a batch does not. | `PhoneNodeActions.kt` `tap`, `scroll` |
| D2 | **iCode asks Android to deliver every event 100 ms late**, and to keep only the last of each kind. The shortest settle waits 60 ms, so it can end before the phone could report the action. The late event then raises the version after the screen was read. This fits the "+1" refusals in #92; it is not proven to be their cause. | `notificationTimeout` in `res/xml/phone_service.xml` and `res/xml-v33/phone_service.xml`, `PhoneSettler.kt` `Quick`; Android `AbstractAccessibilityServiceConnection.notifyAccessibilityEvent` |
| D3 | Any window change refuses the act, even when the target is still there unchanged. | `PhoneSnapshotObserver.kt:103` |
| D4 | Tab needs an open text field or Shizuku, so it stops working once focus leaves the fields. | `PhoneInput.kt:135-140` |
| D5 | Typing into "the focused field" treats a web page as a native app, so a rich editor can show text its page never heard about. | `PhoneInput.kt:75` |

### Reading the screen wrong (found on the phone, in neither issue)

| # | Cause | Where |
|---|---|---|
| D6 | **Every page in Chrome counted as still loading**, so each screen was read 3.5 s late. Chrome keeps the place of its progress bar on the screen, empty, and iCode took the place for the bar. | `PhoneTree.kt` `isLoadingNode` |
| D7 | **Fields, choices and checkboxes in Chrome came without a name.** Chrome 159 hands the name over as Android's "supplemental description", which iCode did not read. The model saw "radio · unchecked" three times and had to guess. | `PhoneTree.kt` `node` |
| D8 | **Scrolling up at the top of a page reloads it**, and a half-filled form is lost: Chrome takes the swipe for "pull to refresh". | `AndroidPhoneControl.kt` `swipe` |

| D9 | **Two quick taps close together are a double tap** to a browser that shows a page in its desktop size. It zooms, and neither tap is a click. A batch taps that fast. The false waiting of D6 had hidden it. | `PhoneGestures.kt` `tap` |

### Extra trips to the model (N+1)

| # | Cause | Extra trips |
|---|---|---|
| N1 | `phone_launch`, the way the assistant is told to prefer, does not return the screen it opened. | 1 for each app opened |
| N2 | A refusal returns words only: the model reads the screen, then tries again. | 2 for each refusal |
| N3 | Only what is in view is listed, though Chrome also gives the fields below. A long form is scroll, fill, scroll, fill. | 2 for each screenful |
| N4 | A batch stops when a window opens, so every drop-down list breaks it. | 2 for each drop-down |
| N5 | Steps can name only elements already read. "Tap Search, type, open the result" cannot be one call. | 1 for each new screen |
| N6 | Waiting is a number of seconds, not "until this appears". | 1 or more for each slow page |

### Around the tools: the loop that talks to the model

Checked in iCode's code and in Anthropic's current documentation. Not tried with a real key. **All four are fixed in Phase 1**: what follows is how it was; section 8 says how it is now.

| # | Cause | Where |
|---|---|---|
| M1 | **After a failed act, the next ones still run.** When a model sends several acts in one reply and the first fails, the rest are carried out on a screen that is not the expected one. Anthropic's rule for its own browser tool is to stop at the first failure. | `NativeAssistantEngine.kt`, `reply.calls.map` |
| M2 | **Old screens are rewritten in the middle of a turn**: from the third screen on, the oldest is cut to one line, and older pictures are dropped. Claude Opus 5.6, Sonnet 5.6 and Fable 5.2 refuse a chat whose earlier messages changed; the 5.1 and 5.5 models may. iCode's built-in list stops at Claude 5, but its user can pick these from the provider's own list. A provider that reuses the unchanged start of a chat has to process the rest again. | `EngineHistory.compactScreens`, since replaced |
| M3 | **Choosing an effort can fail on Claude.** iCode sends a fixed thinking budget; Claude Opus 4.7, 4.8 and all of Claude 5 refuse it. "Auto" sends nothing and works. | `AnthropicProtocol.buildRequestBody` |
| M4 | **Requests to Claude carry no `cache_control`**, so the whole chat is processed again on every step. | `AnthropicProtocol.buildRequestBody` |

### The clipboard

| # | Cause | Where |
|---|---|---|
| C1 | Android lets only the app in front, or the keyboard, read the clipboard. While iCode works in another app, it cannot. | Android `ClipboardService.clipboardAccessAllowed` |
| C2 | **Undo can bring back the wrong text.** In another app iCode cannot save what the user had copied, but still offers undo, which restores an older text. | `PhoneClipboard.kt` `write`, `undo` |
| C3 | Copying replaces what the user had copied. | `PhoneClipboard.kt`; `PhoneInput.kt` `pasteViaClipboardLegacy` |
| C4 | Text over 100 characters (280 for web text) is cut in the screen the model gets, so the model cannot carry it over exactly. | `PhoneReading.kt` `MAX_LABEL`, `MAX_WEB_TEXT` |

### Too many tools

In a workspace the model is offered 70 tools, 24 of them for the phone. The phone tools alone are 20,109 characters, about 5,000 tokens, sent with every request (measured from the built classes; tokens at 4 characters each).

- Three tools open an app: `phone_open_app`, `phone_open`, `phone_launch`.
- Eight tools act on the screen, and `phone_actions` already does the work of five of them.
- Two tools look up and manage apps, and four only look or wait.
- `phone_launch` has 16 fields, most of them for rare cases.

## 3. Is "two-way" control a good idea?

Yes, and Android already offers it. It can report which control got text, what it held before, which got focus, and how far something scrolled. Until Phase 4 iCode listened to four kinds of event only (window state, window content, windows, scroll).

Three limits shape the design:

- **Events are proof when they come, not when they are missing.** Some apps and drawn canvases send none. Then the control is read again; if that shows nothing either, the result says "not confirmed".
- **A text set directly is not reported.** Android reports a changed text only for the field that has the focus, and setting a text does not give it. So where iCode sets the text, the proof is the field read again; the reports prove what goes through the keyboard. Seen on the phone, in Chrome and in Android's own fields.
- **Text events cover the user's own typing too.** So iCode does not ask for them, nor for focus: Phase 3 proves a text by reading its field, which works for both ways of typing. It asks for **presses** only. The user's own come with them and are dropped unread: a press is looked at only while an act of iCode's waits for it, and only in the window of its control.

## 4. Where this differs from #93

- **#93: find controls again by their description each time.** Two rows with the same label would then be refused, and each act would need a full read. The node iCode holds already carries Android's own identity, and refreshing it finds the same control wherever it moved. So: identity first, description to confirm it, a search only when the control is gone.
- **#93: undo text that went wrong.** Undoing is itself a write to another field. Proof comes before typing, so there is nothing to undo.
- **#93: element numbers become hints.** They become better than that: a number stays with its control for as long as it exists. This changes a rule of #83 ("numbers are never valid across versions") on purpose. What #83 protects stays: a changed or missing target is refused before anything is touched.

## 5. The design

Every phone act, one or many, from the assistant or a coding agent, goes through one loop:

**find → bring into view → act → prove → next, or stop with the screen**

| Part | Its one job |
|---|---|
| `PhoneTarget` | Whether a control is still the one that was read, wherever it moved. |
| `PhoneWords`, `PhoneFinder` | A control by its words ("Search", a field's question), an option of a list, words that are to appear. Exactly one match, or refused before touching. |
| `PhoneReports` | The presses the phone reports while an act runs, and whose they were. The loop goes on when the proof arrives, with a limit when it does not. |
| `PhoneNumbers`, `PhoneRow` | The number a control keeps for as long as it exists, and what tells it from others that look the same: the words in its row. |
| `PhoneStep` | What is wanted: tap, type, choose, an option alone, scroll, scroll to words, key, open, wait, until. |
| `PhoneEngine` | The loop, without Android in it, so it is tested without a phone. |
| `PhoneCarry` | The texts *copy* kept, by name, for as long as the turn lasts. |
| `PhoneElementActs`, `PhoneScreenActs` | How each act is done, on a control or without one. Another way is tried only when the first provably did nothing. |
| `PhoneStepOutcome` | The result type iCode has, extended: confirmed, not confirmed, or refused, always with the screen after it. |

**Proof of a tap** (`PhoneProving`). The phone reported the press on the control that was meant, on something in it, or on the row around a plain text; or else the screen shows something new. A press reported on **another** control is no proof, whatever changed. A window that only slides in is no answer. With neither, a second look 300 ms later, and then "not confirmed". A batch stops there, and the acts behind it in the same reply wait until the model has seen the screen. A press that arrived and changed nothing is told as that, so that it is not pressed twice.

**Typing.** A field that accepts its text directly gets it directly. In a web page that is an `<input>`: a box with several lines may be a rich editor, which Chrome shows exactly like a `<textarea>` and whose page does not notice a text set directly. Those get it by keyboard, and only once the focused control is the target *and* the connection is its own (a new session since it got focus, or the same text in both). The field is asked for the focus itself, so there is no place to miss; the proof is there some 30 ms later. Without it nothing is typed or cleared.

**Tapping in a page.** A real button, link or box is told to click: that cannot miss, and needs no waiting. What opens a list, and what the page draws out of plain boxes, may listen to the finger alone and is touched, where nothing lies over it.

**iCode's own clipboard.** Two steps inside `phone_act`: *copy* keeps the full text of a control under a name, *paste* puts it in a field. The text goes from app to app inside iCode: exact, any length the app gives, in the same call, and the user's own clipboard is untouched. It lives in memory, ends with the turn, and never takes a password field.

The phone's clipboard stays for what only it can do:

| Need | How |
|---|---|
| Put what the user copied into a field | The field pastes it itself. The app in front may read the clipboard, so iCode does not have to. |
| Read what a "Copy link" button copied | An iCode window takes the focus for a moment, reads, and gives it back. It asks first, as today, and Android shows its own notice. Tried on the phone: it takes 60 to 80 ms, and an open list stays open, Android's, Chrome's or one the page draws itself. |
| Give the user something to paste | iCode writes it. Always allowed. |

Becoming the phone's keyboard would lift the limit too, but it would replace the user's own keyboard. Not proposed.

**Kept as they are:** what iCode refuses to touch, policy tiers, audit, hand-over, the Smart Batching setting, the hidden keyboard (#60), terminals (#53), the cursor and glow.

**Removed in Phase 3:** `PhoneInputStrategyCache`, one of the two loops of `PhoneActionBatch`, the position rules in `PhoneSnapshotObserver` and `PhoneBatchGuards`, and the second copy of tap, type and scroll. **With the engine (4.5):** the rest of `PhoneBatchGuards`, and `snapshot_version`.

## 6. The tools

What the research says:

| Rule | Source |
|---|---|
| More tools do not mean better results, and overlapping tools confuse. Build a few around whole jobs. | [Anthropic, Writing tools for agents](https://www.anthropic.com/engineering/writing-tools-for-agents) |
| Claude Code has about 20 tools, and the bar for a new one is high. | [Anthropic, Seeing like an agent](https://www.claude.com/blog/seeing-like-an-agent) |
| Aim for fewer than 20 at the start of a turn (a soft suggestion). Join what is always called in sequence. Do not ask for what the app already knows. | [OpenAI, Function calling](https://developers.openai.com/api/docs/guides/function-calling) |
| Never give an element already handed out a new number. Stop at the first failure. Return the new screen with the last result. | [Anthropic, Browser use tool](https://platform.claude.com/docs/en/agents-and-tools/tool-use/browser-use-tool) |
| Keep tools, instructions and earlier messages unchanged during a chat; add only at the end. | [Anthropic, Prefix checks](https://platform.claude.com/docs/en/build-with-claude/preserved-thinking/prefix-checks) |

**Phone: 24 tools become 9.** Everything they can do today stays.

| Tool | Takes over |
|---|---|
| `phone_see` | `phone_screen`, `phone_look`, `phone_foreground`, `phone_wait`. Can wait until something appears, or give one control's full text. |
| `phone_act` | `phone_tap`, `phone_type`, `phone_fill`, `phone_actions`, `phone_scroll`, `phone_drag`, `phone_pinch`, `phone_key`. New steps: open, choose, copy, paste, wait until, scroll until. |
| `phone_open` | `phone_open_app`, `phone_open`, `phone_launch` |
| `phone_apps` | `phone_packages`, `phone_package_ops` |
| `phone_clipboard` | Itself, for the phone's clipboard only |
| `phone_notifications`, `phone_media`, `phone_settings`, `phone_hand_over` | Themselves |

Built in step 5.6, beside the old ones. As a model gets them, with their instructions, they take 14,357 characters instead of 21,192.

`phone_done` goes, as "finish" is already part of an act. `snapshot_version` went with 4.5, as each act finds its control on the screen as it is. `phone_capabilities` moves into setup.

**Setup: 18 tools become 1.** Models, speech, MCP servers, language servers, runtime tools and rules are areas of `icode_setup`. Its first call lists an area with its fields, the next one saves. The model already had to list before it changed something, so that takes no call more; adding something new may take one more. Each action keeps its own approval, as the gate asks about the tool behind.

Built in step 5.9. In a workspace that is 38 tools with the new phone tools (the debug build), and 51 with the old ones (a release), instead of 68. The coding tools stay as they are; they are the next place to look, in their own plan.

**Not chosen: loading tools when needed.** It changes the tool list in the middle of a chat, which costs the cache and which the newest Claude models can refuse.

**Not settled by the research: one `phone_act`, or several small ones.** Anthropic's own browser tool uses small ones, several in one reply. One tool with steps works with every model and coding agent iCode supports, and `phone_actions` has this shape already. Phase 5 measures both before the old ones are deleted.

**Later: Android's AppFunctions** let an app offer its actions directly, without the screen. Android 16 gives them only to authorized system assistants, so iCode cannot use them today ([Android](https://developer.android.com/ai/appfunctions)).

## 7. Trips to the model

Counted from the rules in the code, not measured.

| Job | Now | After |
|---|---|---|
| Open an app, search, open a result | 5 | 2–3 |
| 12 fields over 3 screens, 2 drop-downs | about 10 | 2–3 |
| The target moved | +2 | 0 |
| The target is really gone | +2 | +1 |
| Copy a long text to another app | about 4 | 1–2 |

## 8. Phases

Each phase is cut into small steps, with files and checks, in [phone-control-steps.md](phone-control-steps.md).

| Phase | What | Done when |
|---|---|---|
| **1. The loop** (built, not tried with a real key) | Stop at the first failed act; earlier messages stay unchanged during a turn; effort and caching for Claude (M1–M4). No phone needed. | Tests show each one; one real chat with a Claude key, if the owner has one |
| **2. Proof** | A test page: growing text boxes, same-named fields, a drop-down, a rich editor, a bar over the bottom, late content. Counts wrong-field writes, false "done", time and calls. Tries the clipboard window. | #92 is reproduced on the phone and today's numbers are written down |
| **3. Right field** (built and measured) | `PhoneTarget` and the typing rule (W1–W7, D5), no harm from taps and scrolls (D8, D9) | No wrong-field write in 50 runs of the page |
| **4. The phone reports, one engine** (built and measured) | Reports of presses, no 100 ms delay, waiting ends on proof; single acts and batches share the loop; old paths deleted (D1–D4) | No false "done"; each act faster than in Phase 2; the page passes one by one and as a batch |
| **5. The tools** | The 9 phone tools, iCode's clipboard, screen with every launch and refusal, fields below the fold, targets by words, wait until (N1–N6, C1–C4); then `icode_setup` | The counts in section 7, measured with the old and the new tools on the same jobs |
| **6. Finish** | Coding agents checked on the same engine, docs, then #92 and #93 closed with the owner's OK | |

### What Phase 1 built

- **A failed act stops the ones after it** (M1). Every tool that acts on the phone says that it builds on what the last one did (`AssistantTool.buildsOn`). After a failure, the reply's later acts are answered "Not run"; reading a file or running a command still goes on. A batch that stopped early now counts as failed too: before, it was reported as done.
- **A refused act brings the screen with it**, with a new picture when the model was working from one. This was planned for Phase 5; it belongs here, because the last act, which used to bring the screen, may now not run. Coding agents get the same.
- **A turn's messages only grow** (M2), with Claude, OpenAI, Google and DeepSeek. Older screens and pictures are shortened all at once when they weigh about 24,000 tokens, or a quarter of a smaller model's window. The thoughts written after them are then left out, as Claude requires. OpenRouter, Ollama and a server of the user's own keep the earlier way, shortened at every step: a local server may read less than its model could, and some take only one picture.
- **Effort is sent the way each Claude takes it** (M3): a budget up to 4.5, an effort from 4.6 on and for every newer one. The provider's own model list now also gives a model's window, output limit, pictures and thinking, so a Claude newer than iCode's built-in list works fully when picked from it.
- **Claude keeps the start of a turn** (M4): instructions and tools, and everything up to the newest message. Tokens it kept are counted in the context meter.

Measured on a made-up turn of 40 taps, with 200-line screens and a picture every third step, against a local server that refuses changed history as Claude does: 84% of the text sent had been sent before, unchanged. Shortening at every step, as before, it was 22%, and the server refused the turn as soon as thoughts were sent back.

### What Phase 2 showed

On the test phone, 30 December 2026, 24 runs of 8 jobs through the assistant's own tools, judged by the pages themselves. Chrome shows sites in desktop mode there, as its owner has it.

| Job | One by one: right, calls, time | As a batch: right, calls, time |
|---|---|---|
| Four single lines | 4 of 4, 5 calls, 18.9 s | 4 of 4, 2 calls, 7.7 s |
| Six growing boxes under a bar | **0 of 6**, 8 calls, 37.9 s | **1 of 6**, 5 calls, 23.5 s |
| Text and choices, two fields of one name | **0 of 4**, 16 calls, 105 s | **0 of 4**, 15 calls, 102 s |
| Issue form with a rich editor | 3 of 3, 4 calls, 15.4 s | 3 of 3, 2 calls, 7.9 s |
| Drop-downs and a checkbox | **1 of 4**, 18 calls, 103 s | **1 of 4**, 18 calls, 114 s |
| A page that comes late and moves | 4 of 4, 5 calls, 19.3 s | **3 of 4**, 4 calls, 17.2 s |
| Android's own form | 6 of 6, 9 calls, 2.6 s | 6 of 6, 7–8 calls, 2.4 s |
| Android's own list of 40 rows | 3 of 3, 6–9 calls, 4.5 s | 3 of 3, 7 calls, 4.2 s |

73 of 100 steps were right. Single lines working and growing boxes failing is what #92 says.

- **#92 is W2, let in by W1.** iCode chose the right field and tapped it, then typed through the connection of the field before. In the growing form 8 of 12 texts landed in another field, and iCode answered "done" for 11 of the 12.
- **W4 is seen**: the same text went into the wrong field twice, a quarter of a second apart. **W6 is seen**: batches stopped only because a field had moved down. **W5 is not seen**: the fields that emptied did so all at once, which was D8.
- **The false "screen changed" of #93 is seen** as #93 tells it: expected version 1313, was 1314, and the button was still there.
- **D6 to D8 were new.** D6 is most of the time: 3.5 s of each call on a web page. D7 is why no choice and no checkbox could be told apart. Because of D8, the text and choices the drop-down job had set were lost again.
- **One text went nowhere** in the batch on the moving page: not in its field, not in another, and "done" all the same.

### What reading Chrome right changed (step 3.0)

The same 16 runs, before and after D6 and D7 were fixed: **586 s became 62 s**, 134 calls became 96, and 42 of 68 right steps became 47. Four single lines take 0.9 s instead of 18.9 s.

#92 itself is unchanged by this, as expected: 1 of 12 texts right in the growing form before, none after. And **two jobs fail in a new way**, because the false waiting had hidden it: in the moving page a text went nowhere one by one as well, and in the drop-down batch three taps were answered "done" that the page never got. So 3.0 is not released without 3.1 to 3.4, and the taps wait for their proof (D1).

**Two cures for W1 were tried on the phone.** Setting the text directly was right in 8 `<textarea>`s, but a rich editor showed the text without its page hearing it, and nothing Chrome hands over tells the two apart. Asking the field itself for the focus gave it a new keyboard connection within 25 to 34 ms, 9 times of 9, for both kinds, and the page heard the text. The second one was built.

### What Phase 3 changed

The same 16 runs on the same phone, through the same tools, judged by the pages:

| | Phase 2 | After 3.0 | After 3.6 |
|---|---|---|---|
| Steps right | 42 of 68 | 47 of 68 | **68 of 68** |
| Calls | 134 | 96 | **85** |
| Time in iCode | 586 s | 62 s | **43 s** |

| Job | One by one: right, calls, time | As a batch: right, calls, time |
|---|---|---|
| Four single lines | 4 of 4, 5 calls, 1.1 s | 4 of 4, 2 calls, 0.7 s |
| Six growing boxes under a bar | 6 of 6, 8 calls, 3.1 s | 6 of 6, 4 calls, 2.0 s |
| Text and choices, two fields of one name | 4 of 4, 5 calls, 1.7 s | 4 of 4, 2 calls, 1.6 s |
| Issue form with a rich editor | 3 of 3, 4 calls, 1.3 s | 3 of 3, 2 calls, 0.6 s |
| Drop-downs and a checkbox | 4 of 4, 7 calls, 4.8 s | 4 of 4, 5 calls, 4.4 s |
| A page that comes late and moves | 4 of 4, 7 calls, 3.7 s | 4 of 4, 5 calls, 3.4 s |
| Android's own form | 6 of 6, 9 calls, 2.7 s | 6 of 6, 5 calls, 2.3 s |
| Android's own list of 40 rows | 3 of 3, 8 calls, 5.0 s | 3 of 3, 7 calls, 4.9 s |

- **#92 did not show up in 52 runs** of the two forms that failed (growing boxes, and two fields of one name): 260 of 260 steps right, no text in another field, no false "done". Nor in 24 more after the last change to the typing code (120 of 120).
- **10 of those 52 batches stopped early**, each before touching anything wrong. The test runner had read the page of the run before, and iCode refused the fields that were gone. Two later rounds were spoiled the same way: the runner once picked Chrome's address bar, and once read before the next screen was there. It now waits for the right screen: 8 such batches in a row, none stopped.
- **Between two windows iCode can read an empty screen** and hand it to the model as "nothing in front". Seen once. Waiting for the screen to be there is Phase 4 (4.2).
- **Scrolling up in a half-filled form** no longer reloads it: the texts were still there after a search up and down the page for a choice that does not exist.
- **A tap was not yet proven by the phone itself** (D1): one that did nothing was still answered "done".

### What steps 4.1 and 4.2 changed

Two jobs were added where a tap cannot do what it should: a page whose rows jump under the finger, so that the click lands on the row above, and a button that takes a click and does nothing with it. **Before, iCode answered "done" 8 times of 8. Now it answers "not confirmed", 10 times of 10**, and names the row that got the press.

| The same 16 runs, one round each | After 3.6 | After 4.2 |
|---|---|---|
| Steps right | 68 of 68 | 68 of 68 |
| Calls | 85 | **80** |
| Time in iCode | 43 s | **35 s** |

- **The phone reports a press 5 to 60 ms after a click**, and some 330 ms after a touch in a page that zooms on a double tap. In no run was a tap doubted that had worked.
- **Options of a list are not reported**, Android's own nor Chrome's: the list is gone by then. There the screen is the proof.
- **The keyboard stays away while iCode types** (#60): hidden in 100 looks during a round, and there again when a field is tapped by hand afterwards.
- **A terminal gets what was typed** (#53): in Termux five commands of five came out whole, with quotes, `|`, `&`, `$` and an accent, one by one and as a batch. Other terminal apps were not tried.

### What steps 4.3 to 4.7 changed

They made it right in more cases, not faster: the same 16 runs still take 35 to 37 s, 68 of 68 steps right.

- **A number belongs to one control.** An old "Follow" number is refused once its row shows another person; before, a number was only a place in the last list.
- **A screen that changed is no reason to refuse.** Each act finds its control on the screen as it is, and is refused only when that control is gone or something unseen lies before it.
- **Tab outside a field** takes 98 ms instead of 2.3 s, and does not need Shizuku any more. Other keys without a field still do: the first one takes some 2 s, as Shizuku's helper starts then.
- **On GitHub's public issue list** texts landed in the right field, one by one and as a batch. The first one took 1.2 to 1.8 s, while the page was still loading; the next some 100 ms.

### What the pear's test on the phone changed

Found on 31 December 2026 with one job from iCode's own chat, "open the Clock, then press Home", in one call of two steps on the debug build. **It took 12.7 s and takes 2.2 s now.** Four waits served nothing, and one report was wrong:

| # | Cause | Now |
|---|---|---|
| D10 | **iCode's own chat counted as still loading**: its ring of the context used is a bar that stands still. 3.5 s before the first step. | iCode's own page is never waited for. In another app a bar that stands still is waited for 0.7 s; one that moves, a wheel, and a web page's bar as before. |
| D11 | An app was looked for by its name among all installed ones, each asked for its label and its store: some 1.5 s, again every 30 s. | Only the launcher's list is searched, and only what matches is looked up. |
| D12 | The first call looked at the screen even when its first step opens an app over it: 2.9 s in a chat. | Such a call looks at nothing first. |
| D13 | To confirm that the app is in front, Shizuku's helper was started for the name of its page: 2.1 s. | Android's own word is enough. *Check foreground app* still asks for the page. |
| D14 | **After Home the report showed the app that was just leaving.** It was read before the launcher had come. | Home, Recents, Notifications and Quick Settings wait for the other window, 1 s at most. |

## 9. Risks

- **One look-alike at a time.** Where only one "Like" is on the screen and the next post brings another, iCode cannot tell the two apart and keeps the number. It matters only for a batch that scrolls in between.
- **Setting text on some web editors** may show it without the page noticing. Checked on the phone: React-style fields hear it, one line or several. Rich editors do not, and keep the keyboard.
- **Changing the service's events while it runs** loses the first report: Chrome learns late that presses are wanted. Tried in 4.1: the first tap in Chrome after switching on was answered wrongly, both times. Asked for from the start, it was right after three fresh starts. So presses are asked for as long as Phone Control is on.
- **No delay means more scroll and window events.** Content events, the most frequent, were not merged before either. What it costs the battery in a day is not measured.
- **Some apps never report a press**, those that draw their controls themselves above all. Where such a tap changes nothing on the screen either, iCode says "not confirmed" though it may have worked. It then looks instead of pressing again.
- **Unchanged earlier screens make a long turn bigger**: in the measured turn, 2.4 million characters in all against 0.9 million, most of them already read. Providers that reuse the start charge a part of the price for those; one that does not would cost more, so only four providers do this. A screen that did not change is said to be the same since 4.6; what that saves in real use is not measured.
- **Fewer, larger tools can confuse a small model.** The old tools are deleted only if the new ones do at least as well on the same jobs.
- **Permissions are found by a tool's name.** A renamed phone tool would pass a "Never" setting, and uninstalling would no longer always ask (`PhoneCapabilities.kt` `forTool`, `AssistantGate.kt` `destructivePkgOp`). So permissions change before the tools do.
- **Saved chats name the old tools.** They must keep reading correctly.
- **A batch that goes on when a window opens** could reach a permission dialog. What iCode refuses is checked at every step, on the screen as it is then.
- **Phase 2 needs test runs on the phone**, on iCode debug only, and only with the owner's OK.
