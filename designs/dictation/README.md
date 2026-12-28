# Dictation in Athens: how it starts and ends

One recommended design. Pictures: `overview.png`.
This is the design as a separate designer handed it in; the pictures are mocks. **[unverified]** marks what
was not tested then.

Built differently: the button that waits for the microphone is called `Cancel dictating`, because the bar
has a `Cancel` too, and the keys also count with Shift, as the other Alt shortcuts do.
Escape no longer cancels while the text is written: what was said to the end is not lost by habit.

## What is wrong now

1. **The computer has no visible way to start.** The only way is to type a command into the note that you want to talk to. In the full `/` menu, Dictate is the last built-in entry (`desktop-2-slash-menu.png`). You type in order not to type.
2. **You must first be in a block.** On the phone the microphone appears only when a block is edited. So: find a block, tap it, wait for the keyboard, then find the seventh of eight equal icons. The quick thought, the main use of Wispr Flow, has no path.
3. **The start does not become the stop.** The bar's microphone goes grey while listening. The keyboard way to stop is to type `/finish`, again into the note.
4. **It does not show that it hears you.** The red icon pulses the same way for speech, silence and a muted microphone. With no live words, you learn after stopping that nothing was recorded.
5. **It does not say where the words will go.** This matters more once you can start without a block.
6. **Done and Cancel look nearly alike.** `Done` asks for the `highlight` palette but shows as pale grey, next to a Cancel that throws the speech away.
7. **A slow answer looks stuck.** "Writing it down" is the same after 1 s and 24 s.

## The design in one sentence

**One microphone button is always in sight; press it, talk, press it again.** `Alt+M` does the same.

## 1. Starting on a computer

**Pointer.** A microphone in the top toolbar, between your avatar and Help.
- Same `IconButton` as Help (32 px, ghost, subtle); `MicrophoneIcon`. 44 px on a coarse pointer.
- Tooltip: `Dictate` and the keys, `Alt+M` (`⌥M` on a Mac).
- Shown from `md` up. It stays outside the "More" menu that the toolbar uses under 900 px. Below `md` the navigation bar has it instead.
- Taking the press (`mousedown` + `preventDefault`) keeps the caret in the block. `listeners/unfocus` must also leave the block alone for this button, as it does for the dictation bar.

**Keyboard.** `Alt+M` starts, and `Alt+M` again finishes. It works in a block and with nothing focused. The key press never moves focus.

| Checked | Result |
|---|---|
| Athens' list | Free. `Mod+Alt+M` is Comment, so `Alt+M` must not count with mod. The other Alt shortcuts have that rule already. |
| Firefox | Not in [Mozilla's list](https://support.mozilla.org/en-US/kb/keyboard-shortcuts-perform-firefox-tasks-quickly). Ctrl+M mutes the tab; Ctrl+Shift+M is Responsive Design View. |
| Chrome | Not in [Google's list](https://support.google.com/chrome/answer/157179?hl=en). Ctrl+Shift+M switches profile. |
| Firefox menus | On Windows and Linux, Alt+letter opens a menu. M is none in English, but is in some languages (French "Marque-pages"). `preventDefault` should win, as `Alt+D` relies on today **[unverified]**. |
| Mac | Option+M types `µ` on common layouts. Athens takes the key, so `µ` can't be typed that way. |
| AltGr | On Windows, AltGr can arrive as Ctrl+Alt. That is mod, so it does not start dictation. Also ignore the key when `getModifierState("AltGraph")` is true. German AltGr+M (`µ`) then still types **[unverified on a real keyboard]**. |

Rules for the key: match `keyCode`, as the others do; `preventDefault`; ignore `event.repeat`; ignore Shift. While a dialog is open, or focus is in a field that is not a block, it does not start, but it still finishes.

**Toggle, not hold.** Wispr Flow has [hold](https://docs.wisprflow.ai/articles/6409258247-starting-your-first-dictation) and [press-to-start, press-to-stop](https://docs.wisprflow.ai/articles/6391241694-use-flow-hands-free). Athens takes the second. A web page misses the key release when the permission question or another window takes focus, and one rule then covers mouse, key and thumb.

## 2. Starting on the phone

**Keyboard closed.** The navigation bar gets `Dictate`: Today, Search, **Dictate**, (Notifications), Menu. Same item size as its neighbours, within thumb reach. No keyboard opens.
- With Notifications there are five items. At 320 px each would be 64 px, and "Notifications" is 73 px wide (measured, Inter 12 px). Use `flex: 1 1 auto` instead of `flex: 1` when there are five. The labels total 221 px, so about 20 px stays per item, and the narrowest is over 44 px.

**Keyboard open.** The microphone stays where it is in the editing bar. New: it becomes the stop button while listening, in the same place. The keyboard and caret stay.
- Existing flaw, not part of this work: eight buttons at 320 px are 40 px wide, under the 44 px rule (calculated).

**Wide tablets.** The toolbar has the button; the editing bar has it too while editing.

## 3. Where the words go

Fixed when you start. Moving on afterwards does not change it.

| At the start | The words go | The bar says |
|---|---|---|
| Your cursor is in a block | at the cursor, as now | `After “Ask Ann about”` (last 24 characters before the cursor, `…` in front if cut) |
| The same, no text before the cursor | at the cursor | `In Garden` |
| A page is open, no block edited | a new block, last on the page | `New block in Garden` |
| Zoomed into a block, no block edited | a new block, last under it | `New block under “Order seeds”` |
| Daily Notes, All Pages, Graph, Settings, page history, a page that does not exist | a new block, last in today's note | `New block in today’s note` |

- **The cursor that Athens placed does not count.** On a computer, opening a page puts the caret in its *first* block (`:editing/page-opened`). Dictating then would push speech into an old line. Until you click in a block or press a key in one, treat it as "no block edited". `Alt+M` and the button do not count as such a press.
- If the last block is empty and has no children, use it. A fresh daily note has one.
- Make the block when the text arrives, not at the start. Cancelling then leaves nothing behind.
- Daily Notes always means today, however far you scrolled. Make today's page if it is missing.
- **You see the target as soon as you press**, before the microphone is on. If it is wrong, cancel.

**After writing**
- Cursor in the target block: as now, the caret is after the text.
- New block in view, on a computer, nothing else being edited: the caret goes to its end, so you can go on typing.
- New block in view on the phone: nothing more. The keyboard can't be opened by a script.
- Target not in view: a toast for 10 s, `Added to today’s note` or `Added to Garden`, with `Show`, which goes to the block. Never scroll by itself.

## 4. The dictation bar

Keep the floating bar and its position: centred, 12 px above the bottom bar or keyboard. Change its content. Order, left to right: **cancel ✕, sound bars, two lines of text, Done**. Cancel and Done are at opposite ends so that a thumb does not mix them up.

- Width 352 px, on a phone the screen minus 16 px; fixed, so it does not jump between states. Minimum height 52 px, padding 4 px, gap 12 px (10 on a phone).
- `background.upper`, `separator.border`, radius `md`, shadow `page`: unchanged.
- ✕: 36 px, 44 on a coarse pointer, `XmarkIcon`, `foreground.secondary`, name and tooltip `Cancel`.
- Line 1: `sm`, medium weight; the time in `foreground.secondary`, tabular figures. Line 2: `xs`, `foreground.secondary`, one line, cut with `…`.
- Done: 36 px (44), `highlight` with `highlightContrast`, semibold. Set these colours directly, since the palette name has no effect today.
- Sound bars: five, 3 px wide, 2 px apart, 3 to 22 px high, `error`.

| State | Line 1 | Line 2 | Left | Buttons |
|---|---|---|---|---|
| Asking, first second | `Starting` | target | spinner | ✕ |
| Asking, longer | `Waiting for the microphone` | `Allow it if the browser asks.` | spinner | ✕ |
| Listening | `Listening` `0:07` | target | sound bars | ✕, `Done` |
| 3 s without any sound since the start | `No sound yet` `0:04` | `Is the right microphone on?` | flat bars | ✕, `Done` |
| Last 30 s | `Listening` `30 s left` | target | sound bars | ✕, `Done` |
| Writing | `Writing it down` | target | spinner | ✕ |
| Writing, after 4 s | `Writing it down` | `This can take half a minute.` | spinner | ✕ |
| Failed | `No text yet` | `{problem} The recording is still here.` | none | `Discard`, `Try again` |

- Failed: the text takes the full width and wraps; the buttons are on a second row, right.
- `Listening` appears only when recording has really begun.
- Any sound turns `No sound yet` back into `Listening`.
- At 5:00 it stops and writes, as now.
- You can use Athens as usual while it listens and writes.

**The button you started with** (toolbar, navigation bar, editing bar):

| Stage | Look | Name | Press |
|---|---|---|---|
| None | microphone | `Dictate` | starts |
| Asking | stop square | `Cancel` | cancels |
| Listening | stop square in `error` | `Finish dictating`; the navigation bar shows `Done` | finishes |
| Writing, failed | microphone, `foreground.tertiary`, `aria-disabled` | `Dictate` | nothing |

The stop icon is new: a filled 9 × 9 square, corner radius 2, in the 14 × 14 view box. Toolbar and editing bar also get `interaction.surface.hover` behind it. The navigation bar does not, because there that fill means "you are here".

**Cancelling.** ✕ at any stage drops the recording at once. Escape:
- In a block it does what it does now: closes a menu or leaves the block. Dictation goes on.
- With no block edited and no dialog open, it cancels. Once the state is failed it does nothing, so that a kept recording is not lost by habit.

**Sound level.** An `AnalyserNode` on the stream that is already open. It must not feed the speakers. Take the "no sound" threshold from a real quiet room **[unverified value]**.

**Microphone refused.** Toasts, as now:
- Refused: `Athens may not use the microphone` / `Allow it for this site in the browser, then start again.`
- None found: keep the present words.

**Phone screen.** Ask for a screen wake lock while listening, and let it go after. Otherwise the phone may lock in a long dictation and end it **[unverified on the phone]**. [All major browsers have it](https://web.dev/blog/screen-wake-lock-supported-in-all-browsers.md); if it is missing or refused, go on without.

## 5. Finding it, and access

- **Finding it:** the button is always there, with a word on the phone and a tooltip on the computer. Help lists `Dictate, Alt+M` under App. No tour or hint.
- **No speech service:** no button, no key, no line in Help. The shortcut list is static today, so Help and `pressed` need a check for this. `Alt+M` then does nothing special.
- **Screen reader:** keep `role="status"`, for line 1 and line 2 together. Leave the time and the sound bars out (`aria-hidden`). Announce `Added to …` also when no toast shows. The microphone may pick up the reader's voice; headphones avoid it.
- **Keyboard only:** `Alt+M` starts and finishes, Escape cancels, Tab reaches the bar's buttons. In a block, Tab indents, so leave it with Escape first.
- **Reduced motion:** the bars are information, so they stay, but change four times a second with no easing. The spinner follows the global rule. Nothing else moves.
- **Contrast:** black on `highlight` is about 10:1. `error` on the dark bar is about 3.6:1, enough for an icon, so it is never used for text here.

## Keep, change, remove

| | |
|---|---|
| Keep | the floating bar and its place, one dictation at a time, kept recording and retry, insertion at the cursor, the editing bar's microphone |
| Change | bar content, colours and widths; editing bar's microphone becomes stop; refused text |
| Add | toolbar button, navigation bar item, `Alt+M`, target rules, sound level, `Added to …` toast, wake lock |
| Remove | the `/` command `Finish dictating`; "of 5:00"; the pulsing microphone |
| Remove, after a review of the built version | the `/` command `Dictate`: it only repeated the button and Alt+M |

Also update: ADR 28's table (a navigation bar item), `test/mobile/action-parity.md`, `dictation.spec.ts`, and stories for each row of the state table.

## What others do

- **Wispr Flow, computer:** a key, or a click on its bar. Stop with the same key or ■. Escape cancels ([hands-free](https://docs.wisprflow.ai/articles/6391241694-use-flow-hands-free)).
- **Wispr Flow, Android:** open the keyboard, tap a bubble at the screen edge; Done or Cancel; also a 5-minute limit ([Android](https://docs.wisprflow.ai/articles/2296441257-starting-your-first-dictation-on-android)).
- **Apple:** the microphone key starts and stops; the cursor pulses ([Mac help](https://support.apple.com/guide/mac-help/mh40584/mac)). Escape *keeps* the words there, while Wispr drops them. That is why Escape does not cancel from inside a block here.
- **ChatGPT:** microphone in the composer, moving bars, cancel and confirm ([gallery](https://aiuxplayground.com/gallery/chatgpt-dictation-mode)).
- **Notion:** has voice input for its AI prompts on the desktop ([release note](https://www.notion.com/releases/2026-04-06)); the note doesn't show the interaction.
- **WhatsApp:** hold, or slide up to lock; cancel is away from send **[from memory; the help page could not be read]**. **Gboard:** not checked.

What they share: a visible microphone or one key, the same control to stop, and proof of sound.

## Rejected

1. **A floating microphone over the page**, like Wispr's bubble. Wispr floats because it lives over other apps. Athens has its own bars; a floating button would cover notes, and on the phone it would be a third layer above the bar and keyboard.
2. **Hold to talk.** The most Wispr-like. But a missed key release leaves it recording, five minutes is long to hold, and on a phone holding clashes with scrolling and long press. If toggling feels slow in use, add "hold `Alt+M`, release to finish" first; nothing here blocks it.

## Left out

- Recording several at once, choosing the target from a list, splitting speech into blocks, start and stop sounds, undo for Cancel, a changeable shortcut. None is needed to fix the start, and each adds something to learn.
- A home screen shortcut that opens Athens listening. Worth a later look, but browsers may demand a tap before recording **[unverified]**.

## Check on real devices first

1. `Alt+M` in Firefox and Chrome on a real computer.
2. That tapping the editing bar's microphone keeps the keyboard up in Firefox for Android, also after the first permission question.
3. That recording survives a dimmed screen.
4. That undo removes dictated text also when it made a new block.
