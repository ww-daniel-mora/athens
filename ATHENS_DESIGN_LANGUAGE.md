# Athens design language

Athens should feel like a calm, precise thinking surface: the graph and the
user's words are primary; application chrome stays quiet until it is useful.
This document records durable interface decisions. The Chakra semantic tokens
in `src/js/components/theme/rawSemanticTokens.ts` name what a color or shadow is
for, and a theme gives its value.

## Principles

1. **Content first.** A block remains recognizable as a block when it becomes a
   task, comment, query, or other typed object. Metadata supports the sentence;
   it does not pull the sentence apart or occupy a distant second column.
2. **Progressive disclosure.** Keep the common action inline and immediate.
   Reveal optional structure in a compact secondary rail or an anchored editor.
3. **Keyboard continuity.** Commands enter a flow, Tab traverses its meaningful
   controls, Shift+Tab reverses, Enter commits, and Escape backs out. Completing
   a flow leaves focus at a useful, predictable graph location.
4. **One object, many densities.** Inline blocks, references, sidebars, tables,
   and boards share components and semantics. Context changes density and which
   metadata is visible, not the identity of the object.
5. **Visible state, quiet chrome.** Hover may reveal convenience actions, but
   status, focus, selection, validation, and saved values must never depend on
   hover alone.
6. **Motion explains.** Animate spatial or state continuity, not decoration.
   Motion is interruptible, never coordinates correctness, and collapses under
   `prefers-reduced-motion`.

## Foundations

- Use the typefaces of the theme and the existing type scale. Task titles inherit block
  typography; metadata uses `sm` or `xs`, never illegibly faint helper text.
- Use the existing 4/8px rhythm and `sm`/`md` radii. Fully round shapes are for
  avatars, status dots, and true pills—not every piece of metadata.
- Use `background.*`, `foreground.*`, `separator.*`, `interaction.*`, `brand`,
  and status semantic tokens. Do not embed light-mode grays in components.
- The three-pixel semantic `focus`/`focusInset` shadow is the canonical keyboard
  focus treatment. Dashed borders communicate empty/additive slots, not focus.
- Rows align to the text baseline and wrap locally. Avoid pushing related task
  metadata to the far edge of a wide page.
- Compact task status glyphs remain 16px visually but sit inside at least a
  24px pointer/keyboard target. Align the glyph with the title's first line,
  never with the full height of a wrapped title.

## Themes

- **Nameplate is the voice.** Athens ships with it. The menus take the color of
  the graph, the open row leads into the white page, and titles have flared
  letters.
- **A theme gives the look, and the place of each part.** It is a CSS file that sets
  the properties in `src/js/components/theme/themeFile.ts`. The menus are made of
  parts, such as **Find** and the shortcuts, and a theme says which place each has on a
  wide screen: left, top, second, bottom or menu. A phone has one order for all themes.
- **An open book.** Folio has the references beside the page where there is room for two
  columns. `Page` does this with a container query, so the comments and what is kept open
  count too.
- **Nothing gets lost.** A theme cannot take a part away. What it puts behind the
  button is one click away, and **Dictate** is always in sight.
- **A part is written once.** `athens.views.menu-parts` has each part in three shapes: a
  row, a word in a line, and an icon over a word in the bar. A new part gets all three.
- **The part `graph` is the button of the menu.** Where a theme has a left menu, that is the
  menu standing open: the graph is over it, and the tiles are at its foot.
- **A component uses a token.** A fixed color, corner, shadow or typeface in a
  component stays behind when the theme changes. When no token fits, ask what the
  value is for before you add a property, since themes then have to know it.
- **A menu has letters of its own.** `menu-letters`, `menu-surface`,
  `line-surface` and `page-surface` in `theme.js`, beside `chakra-theme`, say
  which surface a part of the screen is.
- **Panels take their shape from `theme.js`.** The menu, the page and what is
  kept open use `--panel-gap`, `--panel-edge`, `--panel-corner` and `--panel-shadow`.
  They hold the values of the theme on a wide screen and nothing on a phone. What is
  fixed over a panel, such as the toolbar, adds the gap and the edge to its place.
- **Every shipped theme is for all day.** It must be comfortable to read and write in,
  not only fun to look at once.
- **Every shipped theme can be read.** `test/e2e/themes.spec.ts` checks the
  contrast of each, in both modes.

The website has a page on building a theme.

## Menus

- **One door.** One button opens one menu, and it has the name of the open graph on it.
  What is not writing is in that menu, once: the graph, its shortcuts and tasks, its
  places, Settings, Dark mode and Help. The graph is the first row, and pressing it shows
  all graphs, to go to another one or to make one. No other place in the menu has graphs.
- **What belongs to the page hangs on the page.** Its menu is beside its title, and in
  the line at the top once the title is scrolled away. It has the same entries in both.
- **It opens at the button that was pressed.** On a phone the menu and the notifications are
  sheets on the bar, and the bar stays in use under them. On a wide screen the menu hangs
  from its button.
- **One sheet at a time.** Another button changes what the sheet shows, and the same button
  closes it. Choosing something closes it too.
- **What stays the same is lowest,** by the thumb. The lists grow over it, and show a
  few rows until they are unfolded.
- **What is kept open has a pin.** It is there, with a number, only while there is
  something. On a phone it opens a card over half of the page, which stays in use.
- **One look.** Every menu takes its padding, corners, icon size and row height
  from the `menu` recipe in `src/js/theme/theme.js`. A row with a second line is
  `MenuRow`.
- **Words where there is room.** A button of the page's line has its word beside
  the icon, and only the icon where the line is narrow. Its name and tooltip
  stay. The bar of a phone shows its words while a sheet is open or an icon is held.

`designs/menus/` has the drawings, and [ADR 35](docs/adr/0035-one-door-to-everything-that-is-not-writing.md) the reasons.

## Words

- **A field has one word.** "Search", "Email", "Comment".
- **What the screen shows gets no text.** A heading, a button or a list that says it is enough. A choice
  between two buttons, such as "Leave" and "Stay", needs no sentence above it.
- **A warning is one short sentence,** and only where someone can lose or give away something: "Treat a
  token like a password."
- **The rest is in the docs.** What is true but not obvious goes to the website.
- **An offer that cannot work is not there.** A text that explains why a button fails is a sign that the
  button should be gone.

## Changes

- **One way to save.** What someone changes counts at once, everywhere. There is
  no Save button, also not for a part of a window: people cannot know which of
  their changes it is for. A text saves itself when someone leaves its field:
  `SavedInput`. `yarn lint:save-buttons` looks for the others.
- **A button makes, sends or removes something,** and says which: "Make graph",
  "Add", "Delete page". Until then nothing has happened, and Cancel is beside it.
- **A change that fails says so** where it was made, and shows the old value.

## Settings

- **One page.** What is set and then stays is in Settings, in a section of its
  group: you, this device, the graph, the server. A menu or a page has no window of
  its own for settings.
- **One way in.** It opens from the menu, and always at the same place: the list, on a wide
  screen beside its first section. The same button closes it at every depth.
- **It says whom it affects.** The heading of its group does.
- **It counts at once,** as [every change](#changes) does. What the server has to
  keep goes out with `athens.lib.saving.core/save`, and the page says "Saved" or
  "Not saved".
- **The search knows it.** A new setting adds its name to its section in
  `src/cljs/athens/views/pages/settings.cljs`.

[ADR 27](docs/adr/0027-one-settings-page-sorted-by-whom-it-affects.md) has the reasons.

## Task grammar

A task has three presentation layers:

1. **Core:** status control plus editable title. This is present everywhere.
2. **Summary:** priority, due date, assignee, and tags in a compact metadata rail
   directly under or after the title. Empty values are omitted in saved views.
3. **Notes:** ordinary indented child blocks using the same parser and block
   editor as the rest of the outline. Tasks do not introduce a parallel
   description editor.

Creation starts with the core and exposes optional summary fields without
turning the block into a multi-page form. A user can enter a title and commit
immediately. Editing the title is the entry point for a compact inline keyboard
path through assignee, tags, due date, and priority. Empty optional fields only
appear while active in that path; saved tasks show only values they contain.

Density variants:

- `inline`: title plus wrapping summary rail; title-led inline property editing.
- `reference`: status and title, with only urgent due/priority signals.
- `compact`: sidebar and narrow contexts; one-line title, essential signals.
- `table`: column-owned values; no duplicate metadata rail.
- `board`: card title, status implied by column, priority/due/assignee summary.
- `zoom`: the same core/summary grammar with ordinary outline children for notes.

## Interaction and accessibility

- Every icon-only action has a stable accessible name and tooltip.
- Status is not conveyed by color alone. Controls expose the current state in
  their accessible name.
- Metadata editors have visible labels or correctly associated visually hidden
  labels. Validation appears beside the field and is announced.
- Menus and popovers restore focus to their trigger. Saving task creation moves
  focus according to the surrounding block-editor contract, not a timer.
- Tab, Enter, and Escape remain predictable creation accelerators; do not make
  every in-progress task carry a persistent sentence explaining standard keys.
- Narrow layouts wrap the summary below the title. They do not horizontally
  scroll the task row or shrink targets below a usable size.

## Design-to-code evidence

Feature design sources live in `designs/<feature>/`. Each redesign keeps its
Pencil source, review exports, historical inputs, and a short decision log.
Controlled TSX components expose the reviewed state matrix in Storybook. The running
app and Playwright tests remain the behavioral proof.
