# iCode v2: vision and rules

Every page in this folder follows these rules, and so does the app that is built from it. A drawing that breaks one says why.

## Where a drawing goes

A folder for each domain, the same ones as the app's pictures in [iCodeScreens](https://github.com/itzmejanak/iCodeScreens) and as `tools/screens/<domain>.txt`:

| Folder | What is drawn there |
|---|---|
| `entry` | In front of a workspace: first start, Home, Files, Import and Clone |
| `workspace` | Inside one: the tree, the editor, search in files |
| `tools` | Assistant and its floating panel, Git, terminal, find |
| `settings` | Everything under Settings |
| `recovery` | What was not saved, what changed outside, and the two texts side by side. |
| `kit` | The parts and the texts every page shares |

Which page of the app is in which drawing stands in [Pages](Pages.md). What has to work behind it stands in [Behind the Pages](Behind%20the%20Pages.md).

A folder comes with its first drawing. A drawing may hold several pages of its domain, never pages of two.

## The vision

**iCode is an assistant that does real work on your own phone: fast, exact and honest.** It feels like one product, made with care, and a first-time user understands it without help.

Before drawing, ask of every page:

1. Does it take fewer steps than before?
2. Is it clear what happens now, and what to press next?
3. Will it still fit when there is more of it: another agent, another language, another voice?

If something can be left out, leave it out.

**What works stays where it is.** A page people know keeps its layout and gets the new lines, parts and states. Only what is in the way is drawn anew.

## 1. The user decides

- **A good answer is already chosen.** Whoever changes nothing still ends with something that works.
- **A choice counts at once.** No Save, except for what is typed.
- **Nothing starts unasked.** No download before its size was shown and accepted, no Git repository from one tap on an icon, no app opened under "Ask first" without asking.
- **Nothing opens by itself.** A finished task opens no sheet and no panel. Only a tap does.
- **Ask where it is needed.** A permission or a missing part is asked for at the moment it is used. Then iCode goes on with what was tapped.
- **No is an answer.** Skipping never blocks the way, and is not asked again and again.
- **An update keeps every choice.** New defaults are for people who never chose.

## 2. Always honest

- **Say what is true now:** ready, waiting, running, failed. Never "Ready" before it works.
- **No dead end.** What failed says why in a few words and has a button that helps: Retry, Fix, Allow, Sign In.
- **No quiet stand-in.** When something else takes over, the page says so.
- **What runs can be seen and stopped.** The button that starts it becomes the button that stops it. A tap on running work shows its output.
- **Before something is lost,** ask once: what goes, what stays.

## 3. One way for one thing

- **One question, one sheet.** The same question opens the same sheet with the same words: first start, settings, chat and floating panel.
- **The floating panel is not a lesser iCode.** What works in the app works there.
- **The assistant can do it too.** A setting the user can change, the assistant can change when asked, except what is the user's alone for safety.
- **One page for one subject.** No tabs for what fits on one page, no list to set up first.

## 4. How a page is laid out

- **One main button,** at the bottom right, where the thumb is. The others are grey, or a quiet word.
- **A button says what it does** and what it takes: "Set Up · 243 MB", never "OK".
- **News sits at the bottom,** in one bar right above the bottom bar or the message field. The page above never jumps. What needs you comes first, then what failed, then what is running.
- **A mistake is said at its field,** not at the top and not on another page.
- **A long list has a search,** and keeps its height while you type.
- **A state is shown once.** No second line that repeats it, no status dots, no "Saved" footers.
- **Everything stands on a few lines.** Icons share one line, texts the next, and what sits at the left and right edges (←, folders, cards, ⋮, ✕, sliders, gear, bell) stays inside one symmetric `18` outer margin on both sides (`x = 18` left ink edge, `x = 58` text start, `x = 342` right ink edge — touch targets still reach 44–48 to the screen edge). Aligning right-edge icons by their right optical edge keeps wider top-bar icons (sliders, gear) from sticking past narrow row `⋮` dots and gives generous breathing room inside rounded screen corners. Where every row already ends with ⋮, the page head uses sliders for view options instead of repeating ⋮, and `+` lives in the head (at most three icons) rather than floating over the list. The lines are numbers: in the kit page under 11, in the code `IcodeLines`. A page takes them from there and sets none of its own. Measure it, do not guess.

### Home and the inside of a workspace: VS Code

Whoever knows VS Code finds their way at once. Draw these pages as VS Code does, in sizes for a thumb:

- **Home is the welcome page:** Start, Recent, More…, with a large "iCode" on top, search and settings beside it, and iCode's mark at the bottom left.
- **Around the pages of a workspace is one frame:** the tools at the side from the top edge down, with the way back at their head, and the status bar below. Only the middle changes. The chat and the terminal need all of the height: they have no tools and no status bar, and keep the heads they always had: the chat that of every page, the terminal its tabs, only the open one in the accent.
- **No bar on top.** The page begins at the top edge with one line, 52 high, on its own ground: its name, and at most three icons for what is needed most. The rest is under ⋮. Where files are open, their tabs are that line. No page has a search field as its top bar.
- **The Explorer has sections,** lines that show the depth, the open file bright, and names typed in the tree.
- **VS Code's words, colors and letters:** Explorer, Open Editors, Source Control; M for modified, U for not in Git yet, a dot at a folder. They are the exception to "no codes" and "no status dots". The sheet of the file says them in words.
- **The editor is the frame with a file in it.** The code begins on one line, Save stands in the bottom right corner, and the bars above never move while you type.
- **The next step is one button** in one place, and its words say what it is now: Commit, Sync Changes, Publish Branch. In the editor and the terminal it is the bottom right corner: Save, Stage, Stop. In the chat it is the round button in the field: Talk, Send, Stop or End.
- **What runs opens one terminal sheet,** the same for installing, cloning, copying, pushing and a command of the chat: `$_`, title, how it goes, its output from edge to edge, and Copy, Stop or Retry below. See `kit/Terminal Sheet.html`. Texts that are only read, as a licence, are no terminal.
- **In the terminal you see where a command begins.** A line stands between two commands, the time each took at its end, and red or the accent beside one that failed or runs.
- **One accent line in one place.** Where tabs stand over tabs, only the upper row has it. The open one below stands on the page's own ground.
- **Problems, Output, Terminal and Run are one panel,** with the same tabs in the same order on every page.
- **One pear.** In an empty chat it is large on the page, from the first message on it stands in the field, and covers no words. Its face is the true state. Without a chat it stands at the edge, in live voice in the middle. It is never in two places. What waits stands in one line above it, and every question of the assistant stands there too, with its answers at the thumb.
- **The chat is one thing in three places:** its page, the floating panel and live voice have the same field, line, questions and sheets. Over an app its words stand at the pear, only what the user must do stands at the top, and nothing opens by itself in live voice.
- **The model and how long it thinks stand side by side in the field.** A tap on the second takes the next level. It is grey on Auto and has the accent once it is chosen. A model without levels has no such button.
- **A list one searches and picks from looks the same everywhere:** search, a row of filters, rows with what is true of each, ✓ at the chosen one. Models for the chat, the panel and commit messages are one list, and so are the chats.
- **Nothing typed gets lost, and nothing is asked twice:** iCode asks only when two people wrote at the same place. Everything else it puts together, says so in the line, and can undo. Two texts are always compared on the same page, from Git or not. A dead end is never the answer: a text whose file or workspace is gone gets a place.
- **What the assistant did stays in the chat:** its steps unfold in place, and the files it changed are a list with Undo.
- **Actions stand where the thing is:** at the word, at the error, at the changed line. A list of commands is the second way, never the only one.
- **A place in a file is one row everywhere:** search, uses and replace draw it with the same part, and the match itself is always in sight.
- **Long names keep what tells them apart:** a file keeps both ends, a folder loses its beginning.
- **The user lays it out.** Where the tools stand, how full the rows are, and which bars are shown is chosen under Layout in the settings of the workspace, everywhere or only there. A new page reads that choice and has none of its own.
- **What is better on a phone stays ours:** the sheet of an item, Copy or Move then Place Here, one line of news, the pear.

## 5. Texts fit

| Place | Length |
|---|---|
| A row of a menu | one line, up to 40 letters |
| A hint, a notice, an empty page | one or two short sentences, up to 80 letters |
| A question before something is lost | what goes, what stays, up to 100 letters |

- Simple words, as people say them. No codes, no names from inside the program.
- What is true of a whole menu is said once, under it. The docs explain the rest.
- It must also fit with large text and on a narrow phone.

- A comma stands between two facts of a row: “TinyASR, offline”. The dot stands only on a button, before its size: “Set Up · 273 MB”.

More in [Text That Fits](kit/Text%20That%20Fits.html).

## 6. The look

- **Calm:** dark or light ground, plain cards, much room, no decoration. Borders only where they mean something: a field to fill in, the chosen answer.
- **Search is a flat field** without a border, as high as a button, with its text on the line of the names below. Where a page is searched from its top line, the line turns into the field and what is found takes the place of the page. The tools stay, and nothing jumps.
- **The mark in the background** shows only where nothing stands on it.
- **Color has a meaning.** The accent is for what can be pressed or is chosen. Red failed, amber waits, green is done.
- **The user's theme and accent count everywhere,** also in the icons and in the pear's leaf and laptop.
- **Movement explains something,** is smooth, and ends properly. Nothing is cut off halfway, and nothing moves only to be noticed.

## 7. The pear is the assistant

- Wherever the assistant is meant, the pear stands there: no magic wand, no orb, no second character.
- **Its face is the true state.** It listens only while you speak, works only while it works, and waits while the phone plays something.
- One pear at a time. Its size, place and drawing stay the same from state to state.
- iCode's own mark stands for the app, the pear for the assistant.

**In a voice talk:** the phone's own sound stays normal while nobody speaks. It gets quieter only while you or the assistant speak. iCode never hears itself.

## 8. The kit

- **A page is put together from the kit** and measures nothing itself. The parts are in [iCode Design Kit](kit/iCode%20Design%20Kit.html) and in `designsystem/IcodeKit*.kt`, with the same names and sizes.
- **The user comes before the kit.** Do not force a part that does not fit. Draw a new one, say why, and share it with every page. Never a part for one page only.
- **Two parts for the same thing are one too many.** When the new one is in use, the old one is deleted.

## 9. From drawing to app

1. **Draw it first,** in the folder of its domain, with the same file name as in `design/v1` if there was one. The `v1` page stays as it was.
2. **Draw every state,** not only the good one: empty, loading, failed, not allowed, large text, light theme.
3. **List what the old page could do.** Nothing gets lost without being named.
4. **Say what has to work behind it.** What the page shows and the app cannot do yet gets its row in [Behind the Pages](Behind%20the%20Pages.md), with how it fails, how it is stopped and what is kept. Page and back are built together.
5. **Build after the yes,** exactly as drawn. If something has to differ, change the drawing first and say so.
6. **Take the pictures** of every changed state with `tools/capture-screens.py` and compare them with the drawing.
7. **Delete the old page** and everything only it used.
8. **A mistake is fixed everywhere it occurs,** not only where it was seen.

## Is it ready?

- [ ] Fewer steps than before, or the same and clearer
- [ ] Every state is drawn, and each has a way on
- [ ] One main button, and its label says what it does
- [ ] Texts fit, also when large
- [ ] What has to work behind it is written down
- [ ] The same question looks the same everywhere
- [ ] Nothing opens, starts or downloads by itself
- [ ] Only kit parts, or a new one with its reason
- [ ] The pictures match the drawing
