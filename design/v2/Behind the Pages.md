# Behind the pages

The drawings say how a page looks. This says what has to work behind it, so that page and back are built together, one domain at a time. Everything here comes from a drawing in this folder. **Today** was read in the code on 1 January 2027.

**How to use it:** open the drawing and the table of its domain side by side. First the part behind with its tests, then the page, then the pictures.

- [1. Eight rules](#1-eight-rules)
- [2. Shared parts](#2-shared-parts)
- [3. First start, Home, Files](#3-first-start-home-files)
- [4. Inside a workspace](#4-inside-a-workspace)
- [5. Source Control and terminal](#5-source-control-and-terminal)
- [6. Chat, panel, live voice](#6-chat-panel-live-voice)
- [7. Unsaved work](#7-unsaved-work)
- [8. Settings](#8-settings)
- [9. In which order](#9-in-which-order)

## 1. Eight rules

1. **One owner.** The page shows the state and says what was tapped. What happens is decided once, in `domain/` as a plain function or in `data/` by the one part that owns it.
2. **You and the assistant do the same thing.** A button and the assistant's tool call the same function, with the same refusals. What only you may do is listed in `userOnlyBoundaries`.
3. **Refused before the tap.** The function that refuses also gives the reason. The page greys the button and shows it.
4. **Undo before asking.** What can be brought back is done at once, with Undo. A question comes only where nothing can bring it back.
5. **Work can be stopped and leaves nothing half.** It is made beside its place and put there at the end. Stopped or failed, only what was there before is left.
6. **A failure is one of a few known ones.** Each has its words and one button. What is not known shows the program's own words.
7. **Kept, if losing it costs you something.** Written down when it changes, read again at the start. Older files without the new field still open.
8. **Nothing runs because a page is open.** Counting and reading happen when something changed, and only for the rows on screen.

## 2. Shared parts

These come first. Each replaces several that do nearly the same today.

| | Part | Today | What it has to do |
|---|---|---|---|
| S1 | **One job** | `WorkTask` for files, `GitOperationState` for Git, `RuntimeToolWork`, agents, voice models and the update each have their own. `DownloadsRules.of` already makes one row of most. | One record: name, place, step, how far, size, output, can it be stopped, why it failed. The owners stay, each only reports in this form. Language servers join. Home, Downloads, Settings and the news line read it. |
| S2 | **One line of news** | `NoticeBoard`, the setup bar and the update offer do not know each other. | One function picks the line: needs you, failed, running, done. The bell keeps the rest. A new sender is one more entry. |
| S3 | **Undo** | Files have `Trash` and `Restore`. A notice can open, show or run, but not undo. | `NoticeAction.Undo` with what brings it back. Files: out of Trash. Chats and saved commands: hidden at once, deleted when the line has gone or iCode starts again. |
| S4 | **One question** | Five kinds of cards: may it, pause, choice, MCP server, a coding agent. | One record: words, answers, own words allowed or not, who asks. Chat, panel, pear and live voice draw the same one. The first answer counts, the others close. |
| S5 | **What goes on in a workspace** | Nothing. Each page looks itself. | One function from the snapshot: who works, unsaved files, Git, servers that run. The row on Home shows it, and it decides what is greyed. |
| S6 | **Layout** | Indent is kept for all or for one workspace, nothing else. | One small record beside it: tools left, right or below, rail beside the code, row height, letters or words, Open Editors, status bar. Only the frame reads it. |
| S7 | **Three texts** | `LineDiff` compares two. | One function gets the last text read, yours and the file's. It gives back the joined text, and the places that need you. Used by unsaved work and by Git conflicts. |
| S8 | **Copies before each turn** | The helper in Linux can make, preview and restore them. **They never work today:** it starts switched off, and the app sends and reads other names than it expects, so Rewind is always empty. | See [chat](#6-chat-panel-live-voice). |
| S9 | **One list of settings** | `SettingsCatalog` lists pages with words to find them. The assistant's `icode_setup` has a list of its own. | One entry for each setting: name, words, page and place, how it is now, how it is changed. First page, search and assistant read it. |
| S10 | **One list of commands** | `PaletteCommands`, used by the palette only. | Also by ⋮ and by the sheet of a word. Each command says when it can not be used, as today. |
| S11 | **Accounts** | Assistant, voice and Git each test and keep a key in their own way. | The same steps for all: try it, then keep it, then say who it is. Each kind keeps its own store. A key is never shown or logged. |

## 3. First start, Home, Files

Drawings: [first start](entry/First%20Start%20and%20Setup.html), [Home](entry/Home%20Redesign.html), [Files](entry/Files%20Redesign.html), [import and clone](entry/Import%20and%20Clone%20Redesign.html)

| The page shows | Today | What has to work behind it |
|---|---|---|
| A row says what goes on | Branch and time | S5 |
| Search finds older workspaces | Only in Files | The list of all workspaces, by a part of the name. Nothing is read from disk while typing. |
| Empty workspace on Home | `CreateWorkspace` makes it, and does not open it | Made, then opened. A name that is taken is said while typing. |
| Greyed Rename, Move, Delete | `FileRefusals` answers after the tap | The same function is asked when the sheet opens. |
| Pack asks where | `Compress` writes into the same folder, so a workspace is refused | It gets a target folder. The name is free or gets a number. |
| Copy, Move, Place Here | `FileClipboard` and `FolderPick` are two things | One state: what, from where, copy, move, pack, unpack or clone. One function says where it may go. Kept until placed or closed, not over a restart. |
| Make it a workspace | Copy, go there, paste, open | One job: copy to the workspaces, then offer Open. |
| What was left out, by name | A number | Names and reason, the first 200, then a number. |
| A workspace comes | Copy, unpack and clone are three ways | One job (S1) with Stop and Retry. It is made in a hidden folder and renamed at the end, so a cut-off one never looks complete. |
| A clone asks for the account | It fails, you start again | Git's answer becomes one of five: needs an account, no such address, no internet, no room, other. After the sign-in the same clone goes on. |
| Opens nothing by itself | A watched clone opens | The line says it is there, with Open. |

First start: which page shows Linux, and the line for mobile data. `SetupNetwork` knows mobile data already; Wait keeps the wish, and the download starts when there is Wi-Fi.

## 4. Inside a workspace

Drawings: [tree](workspace/Tree%20Redesign.html), [editor](workspace/Editor%20Redesign.html), [search](workspace/Search%20Redesign.html)

| The page shows | Today | What has to work behind it |
|---|---|---|
| Tools where you want them | Fixed | S6 |
| Folders as you left them | All closed (`WorkspaceTree.expanded` is only in memory) | Kept with the open files of each workspace, at most 200. Renamed along, a folder that is gone is dropped. |
| Folders in one row | Source Control has the rule | Moved to `domain/`, used by both. A folder with only one folder in it is read along. |
| Ignored files grey | Not known | `git check-ignore` for the rows on screen, all in one call. Asked again when `.gitignore` changed. |
| A name typed in the tree | A sheet | The same checks as the sheet, while typing. |
| ← to where you were | Nothing | The last 50 places you jumped from, as long as the workspace is open. |
| One place opens at once | Always a list | The function that gets the places decides: one opens, more are listed. |
| Quick Fix under an error | A command for the whole file | The same question to the language server, for that line. Without an answer there is no button. |
| Ask the Assistant | Nothing | A message with file, line and the error's words, in the field. You send it. |
| Find a file | A page of its own (`QuickOpen`) | The same index, asked from the top line. What you opened last comes first, `>` lists the commands. |
| Go to a line | Nothing | `:12` while searching, or Ln below. Too high goes to the last one. |
| Ignored files in the search | `RipgrepCommand` can do it, no switch | The switch, kept with the workspace, off at first. |
| Back to the same result | Starts at the top | Words, choices, folded files and place, kept with the workspace while it is open. |
| Replace in all files | One file only | Built last. First a plan with every line. Then each file is read again and written only if it is unchanged. Open tabs are changed in the editor, not on disk. The end says what was left out. |

## 5. Source Control and terminal

Drawings: [Source Control](tools/Source%20Control%20Redesign.html), [terminal](tools/Terminal%20Redesign.html)

| The page shows | Today | What has to work behind it |
|---|---|---|
| The next step on one button | Commit, pull and push each on their own | One function from what Git reports: commit, pull and push, publish, or nothing. Page, status bar and assistant ask it. |
| Commit takes all | Needs something staged | With nothing staged: stage all, then commit. If the commit fails, staging is taken back. |
| Unsaved text is asked about | Left out silently | Save and Commit, or Commit Without It. |
| Pull and push in one | Two steps | Pull, then push. If the pull stops, there is no push. |
| Merge or Rebase | `pull --ff-only`, then "in the terminal" | The two ways of `git pull`. A conflict opens the conflict page that is there, and Abort works as today. |
| Undo a commit | Nothing | `git reset --soft` to the one before. Only while no branch of origin has it, and not for a merge. |
| Discard with Undo | Gone for good | The file first goes to Trash as it is, then Git puts its own back. Undo only if the file was not changed since. |
| Each change on its own | The editor can do it (`GitLineChanges`, `stageVersion`) | The same function on the page of changes. No second way. |
| Changes of a new or deleted file | Opens the file, or asks to restore | The side that is missing is empty. |
| Files of a commit | Only its text | `git show`, read with the parser for changes that is there. Built last. |
| Never Track It | Nothing | A line in `.gitignore`, for files Git does not know yet. |
| A tab named after its command | `bash 2` | The shell already reports start and end of a command. It also sends its words, as VS Code's does. |
| Closing asks | It ends silently | Only while a command runs (`commandRunning`). |
| The time of a command | Number, folder and how it ended | Also when it started and how long it took, and its row, as long as that is not scrolled away. |
| Scripts of package.json | Android apps and saved commands | `scripts` is read when the page opens. npm, pnpm, yarn or bun by the lock file. |
| The globe | `ManagedProcess.ports` is known | It opens `http://127.0.0.1:<port>`. Only ports of this workspace. |
| A saved command is deleted | Asks | S3 |

## 6. Chat, panel, live voice

Drawings: [chat](tools/Assistant%20Chat%20Redesign.html), [floating assistant](tools/Floating%20Assistant%20Redesign.html), [terminal sheet](kit/Terminal%20Sheet.html)

| The page shows | Today | What has to work behind it |
|---|---|---|
| What an answer changed, with Undo | Nothing that works (S8) | See below |
| A step shows its lines, red and green | There (`AssistantDiff`), for iCode's tools and for coding agents | Nothing new. Long ones are cut for the chat, so All Changes leads to the whole. |
| You write on while it works | Coding agents only (`AgentQueue`) | The same queue for your own model. Kept over a restart. Stop ends the answer, not the queue, and then nothing is sent by itself. |
| One question everywhere | Five cards | S4 |
| Allow once, or for this chat | Both are there, for agents too (`AgentPermissionBroker`) | Nothing new. S4 shows both at the same place everywhere. What always asks still asks. |
| Chats of every place, and All | The panel has the row of places (`AssistantPlace`), the app only its workspace. No All. | The app uses the row too. All joins the lists, newest first, with what works and what waits. Only the lists are read, not the chats. |
| Switch Model | One list for chat, panel and commit messages (`AnswererModelIndex`) | Nothing new. It gets the kit's parts, and your own models end with the way to one more. |
| Undo after deleting a chat | Asks | S3 |
| Ideas that fit | The same three | One function from problems, changes and unsaved files. With none of them, the ones of today. |
| One button, four meanings | Chat and panel decide on their own | One function: send, stop, queue, talk. Both ask it. |
| The same field in the panel | Its own | The part of the chat, with camera and files of the workspace. |

**Undo for an answer (S8)**

| | Rule |
|---|---|
| When | Before each turn that may change files, for every assistant. At most 3 seconds are waited for it, then the turn goes on, and there is no Undo for it. |
| Where | The helper in Linux, as today, in a Git folder of its own. Your repository is never touched. Without Git in the folder there is no Undo, and no button. |
| What | When the turn ends, the copy is compared with the files: that is the list under the answer. Undo puts back only those. One that you or another chat changed afterwards stays, and is named. |
| Redo | Undo makes a copy first, so Redo is the same step. |
| How long | 30 days, at most 500 MB for each workspace. Both are there already. |
| First step | The same names on both sides, with a test that runs the app's words against the helper. Then it is switched on. |

Live voice: how it hears and speaks is not touched.

## 7. Unsaved work

Drawing: [unsaved work](recovery/Unsaved%20Work%20Redesign.html). The part behind can be built first, because nobody sees it.

| The page shows | Today | What has to work behind it |
|---|---|---|
| Both changes stay | Always asks | S7. Joined text is not saved by itself. |
| Choose place by place | Two texts to look at | The places from S7, each with an answer. Save is free when all have one. |
| The same after a crash | `DocumentDraftStore` keeps your text and a mark of the file, not the text it began with | The text it began with is kept too. Older copies without it still open, with more places to choose. |
| The file or workspace is gone | Only a message | The kept text opens. Save makes the file again, or asks for a place. |

## 8. Settings

Drawings: [look](settings/Settings%20and%20Look%20Redesign.html), [code](settings/Code%20Settings%20Redesign.html), [Linux and storage](settings/System%20Settings%20Redesign.html), [about and workspace](settings/About%20and%20Workspace%20Redesign.html), [assistant](settings/Assistant%20Settings%20Redesign.html), [voice](settings/Voice%20Settings%20Redesign.html) (built)

| The page shows | Today | What has to work behind it |
|---|---|---|
| The search finds a setting | It finds pages | S9. A test fails when a setting is not in the list. |
| Auto, with a look for day and night | Match Phone is a switch | The two choices are kept apart. What is set today is taken over. |
| An account for each Git host | `GitCredentialStore` holds one | One for each host, the old one is taken over. Git gets only the one of the host it talks to. |
| iCode asks who you are | You type it | GitHub and GitLab: the account's own address with the token. Other hosts: you type it. The token goes to its host and nowhere else. |
| A token is tried first | It is only saved | Refused: said at the field, nothing kept. No internet: kept, and it says "not tried". |
| A language server with one tap | The command stands there as text (`LanguageServicePresets`) | The command runs as a job (S1), with its output. The size is measured once and written into the list. |
| Tools one after the other | Several ticked, then Apply | A queue. One that fails does not stop the next. |
| Repair keeps the tools | They are gone | The list of iCode's tools is noted before, and installed again after. |
| Linux goes on where it stopped | `PinnedDownload` starts again | The way of the voice models (`LocalModelDownloader`): ask for the rest, check the whole. |
| A scan goes on | Starts again | What was counted stays as long as the app runs. |
| Stop for an agent's install | No way to | A stop in the helper that ends the install with all it started, then removes what it wrote. |
| iCode takes its usual model | You pick models first | A short list of good names for each provider, compared with what the server offers. None fits: you choose. |
| Shared models stay up to date | Sync Changes, Sync All | `reconcile` runs when you change a model, and when the agents' page opens. |
| MCP server in one line | Three fields | The line is split like a shell does. Nothing in it is run while you type. |
| By itself, asks first, never | Four levels for the phone | "Free" and "Notify" become one. What only looks stays quiet, what acts is told. Nothing that asks today stops asking. |
| Links | Greyed without an address | No address, no row. |

## 9. In which order

Each step is finished on the phone, with its pictures, before the next begins. A domain becomes one pull request.

| | Step | Needs |
|---|---|---|
| 1 | **Shared:** S1 job, S2 news, S3 Undo, S5 what goes on. Built, tried on the phone 2027-01-01. | Nothing |
| 2 | **Home, Files, import and clone.** Built, tried on the phone 2027-01-01. | 1 |
| 3 | **Inside a workspace:** S6 and the frame, tree, then editor and search. Built, tried on the phone 2027-01-03. | 1 |
| 4 | **Source Control, then terminal** | 3 |
| 5 | **Chat:** S4 question, S8 copies, queue. Then the panel. | 1 |
| 6 | **Unsaved work:** S7, then the page shared with conflicts | 4 |
| 7 | **Settings:** S9 list, S11 accounts, then page by page | 1 |
| 8 | **First start** | 7 |

Left for the end, because most work and least used: replace in all files, files of a commit, times of commands.

### Step 1, piece by piece

Each piece replaces something and is used at once. Nothing is built for later.

| | Piece | It is used by | What goes away |
|---|---|---|---|
| 1.1 | **One job.** `WorkJobs.of` makes one record of each: Linux, tools, agents, voice models, the update, Git, files. Same words everywhere. A Git transfer knows its name, its workspace and how to ask for it again. | Downloads, the phone's notifications, the sheets of the first start | `DownloadsRules`, and the same six rows a second time in `BackgroundWorkRules` |
| 1.2 | **What goes on in a workspace.** `WorkspaceNow.of`: a question waits, the assistant works, Git runs, files are not saved, servers run. Most important first. | The rows under Recent | Nothing, it is new |
| 1.3 | **Undo.** `NoticeAction.Undo` with what brings it back. It is offered only while that is still in Trash. | Deleting a workspace, a file or a folder | The silent note as the only trace |
| 1.4 | **One line of news.** `News.of` picks one from all there is, by rank. Put away stays put away, until it is new again. | Home and Files | `SetupBar` and `SetupDock`, the update in the top bar and its card that opens by itself |
| 1.5 | **On the phone,** with and without internet. Then the pictures. | | |

**The words of a job**

| | While it runs | When it failed |
|---|---|---|
| Linux | Setting up Linux, Repairing Linux, Starting fresh | Linux was not set up |
| A tool, an agent | Installing Codex, Updating, Removing | Codex was not installed, updated, removed |
| A voice model, the update | Downloading TinyASR | TinyASR was not downloaded |
| A clone | Cloning icode-web | icode-web was not cloned |
| The rest of Git | Pulling my-app | Pull did not work |
| Files | Copying RevPlayer | RevPlayer was not copied |

Below stands how far it is, “14 of 41 MB”, or why it failed. Stop is the word everywhere. What iCode fetched by itself and could not get is no failed job: nobody asked for it.

**The ranks of the news:** a question or an update that has to be, then what failed, then lost text, then what runs, then what is done, then offers. Undo stands above them for the seconds it counts.

**Settled while building it**

| | How it is | Why |
|---|---|---|
| × on a failed job | hides the line; Downloads keeps the job, with Put Away | nothing is lost by a tap |
| × on lost text | hides it until iCode starts again | the text is still there |
| Sign In, Add a key | stand after failures, in amber | a failure is never hidden by a setup step |
| Linux is missing | stands last, without × | it goes once Linux is there |
| An update | “A new version”, not its size | the website does not say the size |
| Files | shows no offers | Home is the place for them |
| Why Git did not work | one list, `GitTrouble`, for the notice and the line: no internet, server not reached, it needs an account, no such repository, the remote is ahead, both sides moved on, your changes are in the way | the page for a clone asks for the account from the same list in step 2 |
| Tried again, failed again | one notification that counts | Retry is a tap away now |

**Left for step 2, because the pages are built there:** Retry for a copy or a move, “icode-web is there” with Open, the copy's sheet that opens by itself, how many MB of a clone, the mark and the bell in Home's bottom bar. The assistant can delete only with a command, so nothing of it is in Trash and it cannot restore: one tool for both comes with Files.

### Step 2, piece by piece

The same rule: each piece replaces something, and the page is built with what stands behind it.

| | Piece | What stands behind it | What goes away |
|---|---|---|---|
| 2.1 | **Home.** Start, Recent with ⋮, More…, its search, a new workspace | `CreateWorkspace` makes it and opens it. The search goes through the workspaces iCode already knows, nothing is read while typing. | The top bar, the mark behind the rows, the sheet “New folder” for a workspace |
| 2.2 | **Notifications.** New, Earlier, from where | The groups are one rule. Where a notification comes from is known already. | The dot in each row |
| 2.3 | **The sheet of an item.** On Home, in Files and in the tree | One function says what is greyed, why, and what helps. It asks the same rules that refuse today. Packing gets a place to go to. | The long list of actions, the refusal after the tap |
| 2.4 | **Files.** Four places at the bottom, the way above the list, pins, one sheet for the look | A folder, Recent, Trash, duplicates and a kind are all a list with a name | The menu at the title, ☰ and ⋮, the page of its own for the views |
| 2.5 | **What you carry.** Copy, Move, Place Here, Once More, Retry | One state: what, from where, what for. One function says where it may go. | `FileClipboard`, `FolderPick`, Cut and Paste, the copy's sheet that opens by itself |
| 2.6 | **A workspace comes.** From a folder, a packed file or an address | One job with Stop and Retry. Made in a hidden folder, renamed at the end. What was left out, by name. | Three ways to do it |
| 2.7 | **Clone.** One field, the account asked for when the server asks | The address is read by one function. Git's answer says what helps, and the same clone goes on. | The progress page, two of three fields |
| 2.8 | **The assistant** deletes to Trash and brings back | The same functions as the sheet | |
| 2.9 | **On the phone,** with and without internet. Then the pictures. | | |

**Settled while building it**

| | How it is | Why |
|---|---|---|
| A tap on a workspace | opens it, in Files too; “Show its files” is in its sheet | the same tap does the same everywhere |
| + | stands at the head of Files, not over the list | nothing covers the last row |
| “Choose several” | under How it looks; a tap on an icon does the same | the sheet of one item is about that item |
| From this phone | always copies; Move in Files still moves | the folder on the phone is never the only copy that goes |
| A packed file | stands in the same list and is unpacked; `.git` is no place for a clone | one way in for everything |
| What stayed out | by name and why, with Copy the List | nothing is missing without a word |
| A workspace packed from Files | goes to the phone's Download | the workspaces hold only workspaces |
| A clone | is a line on Home, nothing opens by itself; its token is asked for when the server asks, and the same clone goes on | it was the only page that held you |
| A clone inside a workspace | shows in the open tree at once | the same function that follows every file |
| A wrong address | Fix goes back to the page with what was typed | one letter is changed, not all of it |
| A token | is never kept with a page's state | Android writes that to the disk |
| The place of a name | “In my-app”, never the whole path | it fits, and says enough |
| What cannot be pressed yet | is the same button, fainter | it is seen what it will be |
| Notifications | name the places as Files does: Workspaces, This phone | one place has one name |
| Trash | the assistant lists it, deletes to it and brings back; deleting for good is only yours | nothing it does is lost |

**Left for the next steps:** the tree's own sheet and its choosing (3), the account's own page (Source Control, 4 and 7).

### Step 3, piece by piece

The tree, the editor and the search are one pull request. The frame, its bars and the rows are in the kit already.

| | Piece | What works behind it | What goes away |
|---|---|---|---|
| 3.1 | **The frame around the tree.** Name, search, New File and ⋮ on the page's own ground; the rail; the line of news; the status bar with the mark, branch, pull and push, problems, bell (its parts are in the kit: `IcodeBarGit`, `IcodeBarProblems`) | The news of step 1 get what belongs to this workspace. The status bar only reads what is known already. | The top bar with the path, the pill on this page |
| 3.2 | **The rows.** Folders that hold one folder share a row, the open file is bright, folders are as you left them, what Git ignores is grey | The rule from Source Control moves to `domain/`. Open folders are kept with the open files, at most 200, and follow a new name. `git check-ignore` is asked once for the rows on screen. | The dot and the letters of its own |
| 3.3 | **Names typed in the tree, and Open Editors** | The checks of the sheet, while typing. Open Editors reads the open files. | `CreateWorkspaceItemSheet`, the sheet for a new name |
| 3.4 | **The sheet of an item, choosing several, Copy and Move** | All of it from Files, nothing twice. Trash is under ⋯. | `ExplorerItemActions`, `SelectionBar`, the bar of its own while carrying |
| 3.5 | **Find a file, and the commands** (S10) | The index of today, asked from the top line: what you opened last comes first, `>` lists the commands | The pages `QuickOpen` and `CommandPalette` |
| 3.6 | **Layout** (S6) | One record, for every workspace or for one, as the indent is. Only the frame and the rows read it. | Nothing, it is new |
| 3.7 | **The editor's page.** Tabs on top, Save in the corner, the keys while you type | The same frame. The last tab closes into the tree. | `EditorEmpty`, the status line of its own |
| 3.8 | **A word, a line, a symbol.** Its sheet, the way back, Quick Fix, Ask the Assistant | One place opens at once. The last 50 places are kept while the workspace is open. Without an answer of the language server there is no button. | The list with one place in it |
| 3.9 | **The sheets:** a change, a tab, two texts, Problems | One question for a file changed on disk and for a draft; nothing is saved before the answer | Two sheets that ask the same |
| 3.10 | **Search in files** | Words, choices, folded files and the place stay with the workspace. The switch for ignored files is off at first. | `WorkspaceFind` with its two modes |
| 3.11 | **On the phone,** with a large project and without Git. Then the pictures. | | |

**What was said before, and counts here**

| | In step 3 |
|---|---|
| Top way D, no bar; no page has a search field as its top | 3.1, 3.5: the magnifier turns the line into the field, and back |
| Save at the bottom right, and Stop in the same button | 3.7 |
| The Git icon starts no repository without asking | 3.1: stays as it is |
| One line above the bottom bar for what is new, nothing opens by itself | 3.1 |
| The feel of VS Code, laid out by the user in the workspace's settings | 3.2, 3.6 |
| Icons of the rail, the rows and the bars on one line | 3.1: measured on the picture, in all three places of the tools |
| The pill at the edge | gone on the tree and in the editor; the other tools keep it until step 4 |
| The pear | floats as it does now |

**Left for the end:** replace in all files.

**Settled while building step 3**

| | How it is | Why |
|---|---|---|
| Search `Aa` (Match case) | off at first (`false`), matching VS Code and `Search Redesign.html` | most searches are case-insensitive; tap `Aa` when case matters |
| Drafts and external changes | `TwoTextsSheet` is used when the file changed outside iCode; unchanged leftover drafts keep the direct Restore confirmation | avoids framing a clean draft as a conflict; Step 6 adds `S7` three-way merge and persisted base text |
| Expanded folders over 200 | tapping folder 201 still expands it in memory; persistence saves the most recent 200 | keeps the tree usable without unbounded saved state |
| Captures and checks | `explorer`, `editor` and `search` were captured in dark, light and AMOLED in `iCodeScreens`; quick search, sheets and the typing key row were verified on-device and in unit tests | matches the three live workspace routes after retiring the old modal pages |

**A row is done when** *(standing criteria applied to every step)*

- [ ] the function behind it has tests for the good case, for each failure, and for Stop
- [ ] the assistant can do it too, or it stands in `userOnlyBoundaries`
- [ ] it was tried on the phone, also without internet where that matters
- [ ] what was kept by an older version still opens
- [ ] the old part is deleted
- [ ] the pictures match the drawing
