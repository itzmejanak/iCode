# First start and setup

What iCode asks at its first start, what it brings to the phone, and what it shows while something is missing. The drawings are in [`design/purposed/First Start and Setup.html`](../design/purposed/First%20Start%20and%20Setup.html).

## The rule

Only the user's answers are stored (`SetupStore`: pages answered, what they asked for, what is still to be said). Whether a part is ready, coming, failed or missing is worked out each time from what iCode knows (`Readiness`), and what to start next follows from both (`SetupRules.next`). So it goes on after a crash, a restart or a reset without a state of its own that could be wrong.

| Part | Comes | Ready when |
|---|---|---|
| Linux | first | the runtime is installed |
| Git and tools | after Linux | none of the standard tools is missing |
| Assistant | after the tools | the agent is installed and chosen |
| Listening | beside the others | the recognizer is on the phone and chosen |

A part that failed waits for **Retry**; the others go on. What a download has already brought is kept: the voice models and LarpCode go on where they stopped.

`SetupCoordinator` is the only one who starts parts. A choice the user makes elsewhere, such as another agent or another speech provider, ends that part of the setup (`heed`).

## The first four pages

| Page | Asks |
|---|---|
| 1 Assistant | who does the work: LarpCode, another coding agent, or a model of their own |
| 2 Voice | the language, and whether iCode listens on this phone; reads answers aloud |
| 3 Keep it running | notifications, background work, device info: all optional |
| 4 Getting ready | nothing: it shows the parts, and can be left at any time |

Every page can be put off. A page answered does not come back, also when iCode was closed in the middle.

## Where it shows

- **Home**: one bar above the bottom bar (`SetupRules.bar`). What needs the user comes before what failed, and that before what is running. "Ready" goes after a tap, or once Home was left.
- **Chat and floating panel**: a page or sheet in place of the message field's use, with the one button that sets it up. While it downloads, a message can be written but not sent.
- **Microphone**: the first tap offers listening on this phone (`ListenRules`).
- **Commit message**: the button opens the same sheet when nothing can write yet.
- **Source Control and Voice settings**: a merge in progress and a missing microphone permission use the same bar.

## Who had iCode before

| They have | They see |
|---|---|
| an assistant and a voice that work | nothing new |
| Android listening, never chosen | it stays; listening on the phone is offered once, at the next tap on the microphone |
| a larger voice model | it stays; Voice settings offer the smaller one to try, then to keep |
| no assistant | the page in the chat; no bar on Home, unless they tapped Later |
| Linux reset | "LarpCode is gone", with its install |

## Defaults

They are in one place, `SetupDefaults`, and reach only people who never chose: LarpCode as the agent, TinyASR as the recognizer for the languages it knows. A language it does not know stays with Android, or a larger model ([local voice engine](local-voice-engine.md)). To change a default, change it there; the pages, bar and sheets take their words and sizes from it.

LarpCode's free models share one pool with a limit, so iCode says "Free to start", never "unlimited".
