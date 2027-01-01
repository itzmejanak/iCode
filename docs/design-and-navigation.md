# Design and navigation

iCode currently uses a phone-first interface. One app page or workspace tool is dominant at a time, and global sheets and floating controls sit above that surface. This page documents the current product; future wider-screen layouts remain in the canonical roadmap.

The drawings are in two folders: `design/v2` has the new look, drawn with the design kit: the first start, which is built, and what is built next. It has a folder for each domain, the same as the pictures in iCodeScreens. `design/v1` has the pages from before it. A page that is drawn anew keeps its name, so the two stand side by side. What every new page follows, and why, is in [`design/v2/Rules.md`](../design/v2/Rules.md). The pear, the brand and the icons both use are beside them, in `design/`.

## Status at a glance

| Area | Status | Scope |
|---|---|---|
| Phone information architecture and navigation model | Done | Implemented and covered by navigation tests. |
| Final visual, animation, touch, and TalkBack checks on a phone | Needs Verification | Source and JVM tests do not prove behavior on every device. |
| Tablet and landscape adaptive layouts | Not Started | The current phone shell is used at every width. See the [adaptive-layout roadmap](./roadmap.md#adaptive-tablet-landscape-foldable-and-multi-window-shell). |

## Information architecture

### Home

Home is the entry point outside a workspace. It provides:

- **Start**: New Workspace, Clone Git Repository, From This Phone. A new workspace needs a name only; made, it opens.
- **Recent**: up to five workspaces opened last. At the end of a row stands what goes on there, else when it was last opened. ⋮ or a long press opens its sheet. More… opens all of them in Files.
- A search through all workspaces, by a part of the name. The keyboard's Go opens the first one found.
- One line of news above the bottom bar, when there is something to say.
- Settings.
- A bar at the bottom: iCode's mark for Linux, amber while Linux waits for the user, then Terminal, Assistant, Downloads and the bell.

iCode's mark stands behind the page only while there is no workspace, so nothing is read on top of it.

**Private** and **Shared** are places in the file explorer. Private is iCode-owned app storage and contains workspaces. Shared is primary phone storage. In the app they are called **Workspaces** and **This phone**. They are not workspace types.

### Files

Files has four places at its foot: Workspaces, This phone, Recent, and Trash. In its head stand +, search, and the sliders for how the list looks; the way to the folder shown stands under its name. A row's ⋮ or a long press opens the same item sheet as on Home; a tap on its icon chooses several. Pinned folders stand above the list at the top of each place. What is being carried takes the line of news until it is placed or put down.

**From this phone** and **In which one?** go through folders with the same rows and say at their foot what their button does now. They keep their own place, so Files stays where it was.

Terminal and Assistant can also open without a workspace. A Home terminal starts in the Linux login home directory. A Home assistant chat has no workspace and uses the login home directory for relative paths. Run, Problems, Output, language services, workspace MCP configuration, and workspace instruction files remain workspace features. After a workspace opens, the outside-workspace Terminal and Assistant pages are removed from the Back path.

**What goes on in a workspace** is worked out in one place, `WorkspaceNow.of`, the most important first: the assistant asks, it works, Git runs, files are not saved, a server runs.

**The line of news** is picked in one place too, `News.of`. Home and Files show it. It never opens anything by itself.

| Comes | What it says |
|---|---|
| for 10 seconds, before all others | Undo, after something was deleted |
| 1 | the assistant has a question; iCode needs an update |
| 2 | a job failed |
| 3 | files were not saved when iCode was closed before |
| 4 | a job runs; a tap shows its output |
| 5 | something is ready, or one step is left to you |
| 6, on Home only | an offer: a new version, an assistant, Linux |

× puts a line away. It stays away until that has ended and comes again; an update stays away until there is a newer one. Notifications and Downloads keep what was put away. Something new to say is one more entry in `News.all`.

Maintainer entry points:

- `app/src/main/java/dev/icode/mobile/domain/news/News.kt`
- `app/src/main/java/dev/icode/mobile/ui/NewsDock.kt`
- `app/src/main/java/dev/icode/mobile/ui/screens/entry/LauncherScreen.kt`
- `app/src/main/java/dev/icode/mobile/ui/screens/entry/FilesScreen.kt`
- `app/src/main/java/dev/icode/mobile/navigation/Navigation.kt`

### Workspace tools and panels

A workspace has six main tools:

1. Explorer
2. Editor
3. Search
4. Source Control
5. Assistant
6. Terminal

Terminal contains the **Terminal**, **Run**, **Problems**, and **Output** tabs. These tabs are panels within one tool, not separate pages in the navigation stack. Search similarly has two main faces, Search in Files and Quick Open.

Each tool keeps its own page history. Switching tools restores the selected tool where it was left. Opening a page that already exists in that tool's history returns to the existing entry instead of adding a duplicate. Tool recency is also unique, so repeatedly alternating between two tools does not create an endless Back loop.

Compose state is retained while a navigation entry remains live. Editor documents additionally own long-lived native editor sessions. Assistant scroll state is saveable for its live page. Terminal scroll is retained by the live terminal session, but text selection is intentionally not retained. Persisted navigation state has JVM coverage; restoration of every native view detail after process death still needs phone acceptance.

Maintainer entry points:

- `app/src/main/java/dev/icode/mobile/navigation/Route.kt`
- `app/src/main/java/dev/icode/mobile/navigation/Navigation.kt`
- `app/src/main/java/dev/icode/mobile/ui/NavigationHost.kt`
- `app/src/main/java/dev/icode/mobile/navigation/NavigationSaving.kt`
- `app/src/test/java/dev/icode/mobile/navigation/NavigationTest.kt`
- `app/src/test/java/dev/icode/mobile/navigation/NavigationSavingTest.kt`

## Floating controls

### Unified floating hub

The unified floating hub appears everywhere while an active workspace is open (`inWorkspace`), and is absent outside a workspace (Onboarding, Home) and on Notifications.

Closed at rest, the hub is a slim edge notch that fades softly and keeps nearly the entire canvas clear. When a notice rings or a tool suggestion is active, it wakes into a compact icon tab (with a swinging bell and unread count, or the suggested tone). Dragging directly on the closed notch after touch slop docks the hub onto any screen edge (Start, End, Top, or Bottom), saved as one app-wide appearance preference.

Tapped, the hub opens flush from its docked edge as a compact `212 dp` panel combining:

- A **3×2 workspace tool pad** (Editor, Terminal, Assistant, Source Control, Search, Explorer) with active accent state, previous-tool mark, per-tool count badges, green circular working borders (e.g., running terminal commands), and deterministic suggestions (which never auto-switch tools). Tapping the current tool from an inner page returns to that tool's main screen.
- A **2-button bottom utility dock** for **Notices** (opening the ringing/single unread notice sheet or Notifications) and **Trash** (opening `ExplorerView.Trash` directly over the workspace with live item count).

Android Back, an outside tap, choosing an action, or six seconds of shown inactivity closes the hub. TalkBack exposes named actions for tool destinations, quick switch, Notifications, Trash, and moving the hub across or along screen edges.

Maintainer entry points:

- `app/src/main/java/dev/icode/mobile/ui/FloatingControls.kt`
- `app/src/main/java/dev/icode/mobile/ui/dock/ToolDock.kt`
- `app/src/main/java/dev/icode/mobile/domain/ToolBadges.kt`
- `app/src/main/java/dev/icode/mobile/domain/ToolSuggestions.kt`
- `app/src/main/java/dev/icode/mobile/designsystem/IcodeFloatingHub.kt`
- `app/src/main/java/dev/icode/mobile/designsystem/IcodeFloatingPills.kt`
- `app/src/main/java/dev/icode/mobile/domain/FloatingPills.kt`

### Floating assistant

The pear floats over iCode's own pages and, with phone control on, over other apps. It gives way to the hub and to a page's bars, never the other way round. Its place and its panel are described in [Bubble, glow, and system overlays](voice-and-phone-control.md#bubble-glow-and-system-overlays), its look in [The assistant's pear](#the-assistants-pear).

## Sheets, overlays, and pill state

Bottom sheets are iCode's global in-app modal pattern. The root sheet host lets any composed screen present a sheet while retaining the caller underneath. Several sheets can be open; the newest is on top. Sheet routes also keep the preceding route composed and visible beneath the overlay.

A sheet blurs and dims what is below it. An outside tap, swipe-down where supported, a close action, or Android Back closes the top sheet.

The floating stack follows these rules:

- Once shown, it stays composed. Opening a sheet no longer disposes the pills.
- Pills are hidden while any sheet is open and while the Notifications page is visible. Hidden pills have no placement, touch target, semantics, or system-gesture exclusion.
- Pill-local state survives hiding. This includes an expanded dock, resting state, drag state, and saved edge position.
- Visible-duration timers pause while the hub is hidden and resume with the remaining duration. The hub's six-second close timer and kept-notice wake or ring delays use this rule.
- The short touch-to-rest timer intentionally continues while hidden. Momentary confirmation timing also remains immediate because delaying it until a later context would be misleading.
- Nested sheets keep the hub hidden until the final sheet closes.

Composition and timer arithmetic have JVM tests. The first rendered sheet frame, animation order, real touch handling, and TalkBack behavior remain **Needs Verification** on a phone.

Notifications distinguish work that needs attention, completed information retained in history, and momentary confirmations. Needs-attention items ring and count. Completed informational items remain in Notifications without ringing or counting. Deleted files wait in Trash for 30 days and are reachable directly from the floating hub's Trash button.

Maintainer entry points:

- `app/src/main/java/dev/icode/mobile/ui/IcodeApp.kt`
- `app/src/main/java/dev/icode/mobile/designsystem/IcodeSheetHost.kt`
- `app/src/main/java/dev/icode/mobile/designsystem/IcodeFloatingStack.kt`
- `app/src/main/java/dev/icode/mobile/designsystem/IcodeFloatingPills.kt`
- `app/src/main/java/dev/icode/mobile/ui/NoticeHost.kt`
- `app/src/test/java/dev/icode/mobile/designsystem/IcodeFloorsTest.kt`
- `app/src/test/java/dev/icode/mobile/designsystem/PillsShownTest.kt`

## Android Back

Back is handled from the most local visible layer outward:

1. A transient owner handles it first: the top sheet, an in-sheet page, menu, picker, selection mode, or an unsaved-settings confirmation.
2. If no transient layer handles it, an expanded tool dock closes. A sheet disables the dock's Back handler, so one Back closes the sheet without collapsing the preserved dock state.
3. An inner page pops from the current tool's history.
4. From a tool's main screen, Back returns to the previously used tool as it was left. The tool just left is removed from Back recency to prevent loops.
5. With no prior tool, Back returns to the app stack and Home.
6. Outside a workspace, Back pops app pages to Home. At Home, Android owns the final Back action.

Back does not close or discard an editor document. Screens with unsaved form values install their own confirmation before navigation can remove them.

## Design system and appearance

### Tokens

Feature UI consumes semantic tokens instead of choosing local colors and dimensions. The main token groups are colors, typography, spacing and metrics, shapes, sizes, and tones. `IcodeTheme` maps the same palette into Material 3 and exposes UI text scale, compact spacing, and border-line preferences through composition locals.

The implementation lives under `app/src/main/java/dev/icode/mobile/designsystem/`. Palette and appearance models live under `app/src/main/java/dev/icode/mobile/domain/` and the appearance settings screens under `app/src/main/java/dev/icode/mobile/ui/screens/settings/`.

### Themes and accent

The available theme families are Dark, Light, and AMOLED. The current catalogs contain 16 Dark variants, 13 Light variants, and 18 AMOLED variants. Each family remembers its selected variant. **Match Phone** follows the system light/dark mode while retaining the chosen night family. Missing or retired variant identifiers fall back to an iCode palette.

Accent color is app-wide. It can use the current variant's default, one of eight presets, or a custom six-digit RGB value. As text, an icon or a line it is drawn darker or lighter, in its own hue, wherever it would read below 4.5:1 on a page or a card (`IcodeColors.Accent`); a filled area keeps the exact color (`IcodeColors.AccentFill`), with black or white text by readability. The picker's preview shows both and says when text is drawn darker or lighter. The accent reaches controls, editor state, terminal colors, and related semantic tokens; Android notification tint and the launcher icon keep the product brand color.

Palette tests check text and syntax readability and icon/accent contrast. Those checks do not replace a visual pass on every supported phone.

### Text scale and density

UI text scale ranges from 100% to 150% in 5% steps. It affects app interface typography. Editor, Markdown/code, and terminal text sizes remain independent.

Compact Layout is enabled by default. It changes spacing density, not navigation structure. In Compact mode, the shared spacing steps are 8, 12, 16, 20, and 24 dp; turning Compact off adds 4 dp to those steps. The smallest 4 dp step is unchanged. Touch targets remain at least 48 dp even in dense code-oriented surfaces.

The full text-scale matrix across all screens remains **Needs Verification** on a phone.

### Border lines

Border Lines is enabled by default. Turning it off removes one-dp lines that only mark a surface edge, such as card, menu, top-bar, sheet, and foot-bar boundaries. It does not remove control boundaries, focus and selection indicators, warning/error lines, or meaningful separators. Borderless palettes adjust surface lightness so adjacent surfaces remain distinguishable.

Palette and unit tests cover the rules. The complete Dark, Light, and AMOLED phone matrix remains **Needs Verification**.

## The assistant's pear

The assistant has one face, a blue pear, wherever it is. iCode's mark means the app: the editor's empty page, About, notifications, the launcher icon. A model or provider without a logo gets `IcodeIcons.Model`, because it is not the assistant.

| Where | What | Code |
|---|---|---|
| Floating, 64 dp | The bubble | `ui/phone/PhoneBubble.kt` |
| The chat page | Large over an empty chat, otherwise small on the message field | `ui/screens/tools/ChatPear.kt` |
| Live voice, 96 dp and 176 dp | In a light that follows the sound | `ui/LivePear.kt` |
| In the floating panel beside a reply and in its menu, and on the Done note | The face without arms and sign, which small ones cannot show | `designsystem/pear/Pear.kt` |
| Bars, dock, Settings, the commit-message button | One color, on the grid of the icons beside it | `IcodeIcons.Assistant` |

There are never two of them for one assistant on a page, and never none: the chat page and live voice draw it themselves, and the floating one is away meanwhile. So it is for every page, bar and sheet with a `Pear` in it: the drawing itself reports it (`IcodeFloors.faceShown`), no page has to.

### What it shows

`domain/PearState.kt` decides it for every place, without Android in it. The first of these that is true shows:

1. **Pressed:** a finger is on it.
2. **Surprised, Confused:** for a moment, when the user pressed Stop or cut in, or when it listened and no word came. Noise startles nobody.
3. **Asking:** a question waits.
4. What goes on: **Connecting, Listening** (in live voice only while the user speaks; until then it is Idle), **Speaking** (sound is really playing), **Acting** on the phone, with the Android key it presses, **Working** (a command runs, whatever an agent calls its tool), **Sleepy** (waits to try again; without internet the words say so), **Thinking, Muted**, and **Error** of live voice.
5. What just happened: **Done**, **Celebrating** after five minutes or more, **Error**, **Sad** without internet, **Hello**, **Excited** once when it was just set up, **Happy** in an empty chat. A turn the user stopped says nothing more.
6. How it rests: **Tucked** at a side, **Low** at the bottom, or **Idle**.

Each state goes by a fact the app knows. What a coding agent does not report is not guessed: Antigravity's protocol has no word for trying again, so there the pear goes on thinking. `ui/PearMoments.kt` keeps what only just happened. A state stays at least 0.6 seconds, so quick steps do not flicker; a question, an error and a finger do not wait.

### Changing it

`design/bubble/build.py` is the only source of the drawing. It writes `assets/pear/pear.json` for the app, the pictures in `design/bubble/`, and the live parts of the design page, [Pear Assistant](../design/v1/Pear%20Assistant.html). Change it there, run `python3 design/bubble/build.py`, and never edit what it writes: the UI check fails when a file does not follow. `PearFileTest` holds the app to the file, `IcodeIconsTest` the small icon to the drawing.

- The body stays blue. Leaf, signs and laptop take the user's accent through `Oklch.vivid`, which keeps a strong color strong. What is drawn on a sign is black or white, by the same rule as text on the accent.
- AndroidSVG makes the pictures once for each accent, off the main thread. After that only positions change: movement and light draw, and compose or lay out nothing.
- What goes on keeps moving. Everything else stands still after ten seconds, and always when it is covered or Android's animations are off.

## Loading and action vocabulary

User-started work makes the action itself busy immediately and blocks accidental repeat activation. The control keeps its label and tone. A spinner appears only after 150 ms, which avoids flashing for work that finishes quickly. Busy semantics announce “Working.” Work that can be stopped from the same button shows a stop icon inside the turning ring, as the commit message does. Coordinators clear busy state in `finally`, including failures and cancellation.

Other waits use a consistent vocabulary:

- Skeleton rows reserve the eventual list shape instead of showing a false empty state.
- Page waits use a loading line with concrete words and a polite live region.
- A single value uses “Checking…”.
- Measured long work uses one progress track; unknown progress is indeterminate.
- Confirmation sheets remain open and make the confirming action busy until work finishes.

See `app/src/main/java/dev/icode/mobile/designsystem/IcodeLoading.kt` and the shared action tracking under `app/src/main/java/dev/icode/mobile/domain/`.

## Notices and accessibility

A notice records its source, place, detail, raw output where relevant, available actions, and repeat identity. The place is captured when work starts, so a later completion still points to the workspace, repository, branch, or file where it began.

- **Needs attention** notices ring, count, stay in Notifications, and may become Android notifications.
- **Completed** notices remain in history without ringing or increasing the attention count.
- **Momentary** confirmations are transient.

The UI is expected to provide names for icon-only actions, state descriptions for busy controls, polite live-region updates, at least 48 dp targets, selected-state semantics, and non-color indicators for important state. The dock also provides TalkBack actions for destinations and movement. Color is not the only state signal.

These accessibility mechanisms are present in code and covered where practical by JVM tests. End-to-end TalkBack focus, announcements, drag actions, sheets, held notices, and busy controls remain **Needs Verification** on a phone.

## Wider-screen roadmap

**Status: Not Started**

Tablet and landscape adaptive layouts are not implemented. iCode currently keeps the same single-surface phone hierarchy and floating dock at wider sizes. Width classes, persistent regions, resizable panes, rails, and wider activity navigation are required by the [adaptive-shell roadmap](./roadmap.md#adaptive-tablet-landscape-foldable-and-multi-window-shell); they are not current product behavior.
