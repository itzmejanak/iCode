# iCode v2: vision and rules

Every page in this folder follows these rules, and so does the app that is built from it. A drawing that breaks one says why.

## The vision

**iCode is an assistant that does real work on your own phone: fast, exact and honest.** It feels like one product, made with care, and a first-time user understands it without help.

Before drawing, ask of every page:

1. Does it take fewer steps than before?
2. Is it clear what happens now, and what to press next?
3. Will it still fit when there is more of it: another agent, another language, another voice?

If something can be left out, leave it out.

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

## 5. Texts fit

| Place | Length |
|---|---|
| A row of a menu | one line, up to 40 letters |
| A hint, a notice, an empty page | one or two short sentences, up to 80 letters |
| A question before something is lost | what goes, what stays, up to 100 letters |

- Simple words, as people say them. No codes, no names from inside the program.
- What is true of a whole menu is said once, under it. The docs explain the rest.
- It must also fit with large text and on a narrow phone.

More in [Text That Fits](Text%20That%20Fits.html).

## 6. The look

- **Calm:** dark or light ground, plain cards, much room, no decoration. Borders only where they mean something: a field, the chosen answer.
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

- **A page is put together from the kit** and measures nothing itself. The parts are in [iCode Design Kit](iCode%20Design%20Kit.html) and in `designsystem/IcodeKit*.kt`, with the same names and sizes.
- **The user comes before the kit.** Do not force a part that does not fit. Draw a new one, say why, and share it with every page. Never a part for one page only.
- **Two parts for the same thing are one too many.** When the new one is in use, the old one is deleted.

## 9. From drawing to app

1. **Draw it first,** here, with the same file name as in `design/v1` if there was one. The `v1` page stays as it was.
2. **Draw every state,** not only the good one: empty, loading, failed, not allowed, large text, light theme.
3. **List what the old page could do.** Nothing gets lost without being named.
4. **Build after the yes,** exactly as drawn. If something has to differ, change the drawing first and say so.
5. **Take the pictures** of every changed state with `tools/capture-screens.py` and compare them with the drawing.
6. **Delete the old page** and everything only it used.
7. **A mistake is fixed everywhere it occurs,** not only where it was seen.

## Is it ready?

- [ ] Fewer steps than before, or the same and clearer
- [ ] Every state is drawn, and each has a way on
- [ ] One main button, and its label says what it does
- [ ] Texts fit, also when large
- [ ] The same question looks the same everywhere
- [ ] Nothing opens, starts or downloads by itself
- [ ] Only kit parts, or a new one with its reason
- [ ] The pictures match the drawing
