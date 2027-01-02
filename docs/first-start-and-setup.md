# First start and setup

What iCode asks at its first start, what it brings to the phone, and what it shows while something is missing. The drawings are in [`design/v2/entry/First Start and Setup.html`](../design/v2/entry/First%20Start%20and%20Setup.html).

<p>
  <img src="https://raw.githubusercontent.com/itzmejanak/iCodeScreens/main/dark/entry/start/first-start/assistant.webp" alt="The assistant" width="200">
  <img src="https://raw.githubusercontent.com/itzmejanak/iCodeScreens/main/dark/entry/start/first-start/voice/default.webp" alt="Talk to it" width="200">
  <img src="https://raw.githubusercontent.com/itzmejanak/iCodeScreens/main/dark/entry/start/first-start/running.webp" alt="While iCode is away" width="200">
  <img src="https://raw.githubusercontent.com/itzmejanak/iCodeScreens/main/dark/entry/start/first-start/getting-ready.webp" alt="Getting ready" width="200">
</p>

## The rule

Only the user's answers are stored (`SetupStore`: pages answered, what they asked for, what is still to be said). Whether a part is ready, coming, failed or missing is worked out each time from what iCode knows (`Readiness`), and what to start next follows from both (`SetupRules.next`). So it goes on after a crash, a restart or a reset without a state of its own that could be wrong.

| Part | Comes | Ready when |
|---|---|---|
| Linux | first | the runtime is installed |
| Git and tools | after Linux | none of the standard tools is missing |
| Assistant | after the tools | the agent is installed and chosen |
| Tools added to them | after the assistant, which does not wait for a large one | all of them are installed |
| Listening | beside the others | the recognizer is on the phone and chosen |

A part that failed waits for **Retry**; the others go on. What a download has already brought is kept: the voice models and LarpCode go on where they stopped.

The tools may come in more than one run of the installer. They are counted as one (`SetupTools.work`): "Installing Node.js · 4 of 5" stands the same on the page, on Home, in Downloads, in the notification and in Runtime Tools.

`SetupCoordinator` is the only one who starts parts. A choice the user makes elsewhere, such as another agent or another speech provider, ends that part of the setup (`heed`).

## The first four pages

| Page | Asks |
|---|---|
| 1 Assistant | who does the work: LarpCode, another coding agent, or a model of their own; each of the last two from a sheet |
| 2 Voice | the language, from a sheet with a search; who listens; who speaks; whether answers are read aloud |
| 3 Keep it running | notifications, background work, phone storage, device info: all optional |
| 4 Getting ready | nothing: it shows the parts, and can be left at any time. A tap on a part shows what its installer says |

Every page can be put off. A page answered does not come back, also when iCode was closed in the middle.

Phone storage is on page 3 because the user grants it before the first chat. Without All Files Access, phone folders look empty to the user, the assistant, and coding agents, which cannot tell a missing permission from absent files ([Workspaces and files](workspaces-and-files.md#phone-storage-permission-boundary)). Each feature asks again when it needs the access.

## The sheets

A question with more answers than a page shows opens a sheet (`ui/setup/`), the same one wherever it is asked. Choosing closes it and starts nothing.

| Sheet | Lists | Also in |
|---|---|---|
| Another coding agent | the agents beside the default, with what each needs and its size (`SetupDefaults.offer`) | the chat |
| Your own model | the kinds of provider; the key or address is asked on its form, later | the chat, Settings › Assistant › Providers |
| Your language | the phone's first, then every other; found by its own name, by the user's, by the English one or by its code (`HeardLanguages`), and with what hearing it on this phone takes; one as a country speaks it is found by the search. It is voice's one language, kept whoever listens later | Settings › Assistant › Voice |
| Git and tools | every runtime tool: what can be added first, then what is here or on its way (`SetupTools`). **Choose** opens it, also while something installs; one with a licence shows its text before it is added | |
| Who listens | every recognizer that knows the language (`LocalModelCatalog.knowing`), then Android, then the user's cloud services | Settings › Assistant › Voice, which can also remove a model and add a service |
| Who speaks | the phone's voice, then this phone's own voices, those that speak the language first, then cloud services | the same page |

On the first start the voice's rows and sheets work on a draft: until **Use This** nothing changes and nothing is downloaded.

**What a part says** is worked out from its installer's own lines (`SetupOutput`), and stays there once the part is done.

**An agent that needs an account** is not ready once it is installed: the last page and the line of news say "Sign in to Codex" until it has one, or until a provider of iCode's answers in its place (`Readiness.signIn`).

## Where it shows

- **Home and Files**: the setup's part of the [line of news](design-and-navigation.md#home) (`SetupRules.news`). What it fetches is said once, as the setup. "Ready" goes after a tap, or once Home was left.
- **Chat and floating panel**: a page or sheet in place of the message field's use, with the one button that sets it up. While it downloads, a message can be written but not sent.
- **Microphone**: the first tap offers listening on this phone (`ListenRules`).
- **Commit message**: the button opens the same sheet when nothing can write yet.
- **Source Control and Voice settings**: a merge in progress and a missing microphone permission use the same bar.

## Who had iCode before

| They have | They see |
|---|---|
| an assistant and a voice that work | nothing new |
| Android listening, never chosen | it stays; listening on the phone is offered once, at the next tap on the microphone |
| a larger voice model | it stays; the sheet "Who listens" has the smaller one too, and once that is used, a bin frees the larger one's room |
| no assistant | the page in the chat; no bar on Home, unless they tapped Later |
| Linux reset | "LarpCode is gone", with its install |

## Defaults

They are in one place, `SetupDefaults`, and reach only people who never chose: LarpCode as the agent, TinyASR as the recognizer for the languages it knows. A language it does not know stays with Android, or a larger model ([local voice engine](local-voice-engine.md)). To change a default, change it there; the pages, bar and sheets take their words and sizes from it. The sizes are those of the installers' downloads: change them when an agent grows.

LarpCode's free models share one pool with a limit, so iCode says "Free to start", never "unlimited".
