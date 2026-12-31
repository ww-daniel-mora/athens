# Hover inventory

Every hover site in `src/js` and `src/cljs`. A finger reaches what a mouse
finds by hovering, except where a row says `none` and why. `scripts/check-input-signals.sh` fails when a
file + signal pair in source has no row here, or a row matches nothing.

- **Classification** is `styling only`, `reveals action` or
  `reveals information`.
- **Tap equivalent** (for the two `reveals` classes) is the tap path read from
  the code, or `none` with the reason. Nothing here was checked on a device.
- `tooltip` means a `SimpleTooltip` or `Tooltip.Root`, which opens on hover.
  Native `title` attributes are not tracked.
- One file + signal can have several rows. Do not use `|` inside a cell.

| File | Signal | What hover does | Classification | Tap equivalent |
|---|---|---|---|---|
| `src/cljs/athens/lib/text_field/core.cljs` | `on-mouse-enter` | Passes the block editor's drag-select handler through to the textarea (see the `field.cljs` row) | reveals action | none: selecting several blocks by touch is not supported |
| `src/cljs/athens/lib/text_field/core.cljs` | `onMouseEnter` | Same pass-through, React prop name | reveals action | none: selecting several blocks by touch is not supported |
| `src/cljs/athens/parse_renderer.cljs` | `_hover` | Keeps a hashtag from being underlined | styling only | |
| `src/cljs/athens/self_hosted/presence/views.cljs` | `tooltip` | Names everyone on a block; the avatar stack shows only one | reveals information | tap the avatars (below md they are hidden, and the graph's row in the menu shows the people) |
| `src/cljs/athens/features/outline/impl/plain.cljs` | `_hover` | Background and underline change on a block reference | styling only | |
| `src/cljs/athens/views/athena.cljs` | `_hover` | Suppresses the hover background on search results | styling only | |
| `src/cljs/athens/views/athena.cljs` | `onMouseMove` | Moves the selected search result to the one under the pointer; tapping a result opens it directly | styling only | |
| `src/cljs/athens/features/outline/impl/tree.cljs` | `onMouseOver` | Shows the collapse toggle of the hovered block | reveals action | tap the block's text to edit it, which shows the toggle, then tap the toggle |
| `src/cljs/athens/features/outline/impl/tree.cljs` | `onMouseOver` | Mounts the hovered block's textarea so a click lands in it | reveals action | tap the block's text, which starts editing |
| `src/cljs/athens/features/outline/impl/tree.cljs` | `onMouseLeave` | Hides the toggle and textarea again | styling only | |
| `src/cljs/athens/features/editor/impl/field.cljs` | `on-mouse-enter` | With the mouse button held, extends a multi-block selection to this block | reveals action | none: selecting several blocks by touch is not supported |
| `src/cljs/athens/features/reactions/core.cljs` | `tooltip` | "React with X" on each quick-reaction menu item; no shortcut text is passed | reveals information | the menu item itself shows the emoji; the tooltip adds nothing else |
| `src/cljs/athens/features/comments/impl/panel.cljs` | `:hover` | Hides the divider under the thread disclosure row | styling only | |
| `src/cljs/athens/features/comments/impl/panel.cljs` | `revealOnHover` | A thread's Resolve and Unfollow | reveals action | under a coarse pointer they always show |
| `src/cljs/athens/features/pages/impl/graph.cljs` | `onNodeHover` | Highlights the nodes linked to the hovered node | reveals information | tap the node, which highlights them and shows its title; a second tap opens the page |
| `src/js/components/MainMenu/GraphSwitcher.tsx` | `tooltip` | The name of a person who is in the graph, and of the button that copies its link | reveals information | hold the button |
| `src/js/components/MainMenu/PeopleOnPage.tsx` | `tooltip` | The name of a person who is on the page | reveals information | hold the button |
| `src/js/components/AppToolbar/PageTools.tsx` | `_hover` | Makes the Dictate button lighter | styling only | |
| `src/js/components/AppToolbar/AppToolbar.tsx` | `tooltip` | The name of a toolbar button, with its keys | reveals information | hold the button; the word is beside the icon where the line has room |
| `src/js/components/AppToolbar/PageTools.tsx` | `tooltip` | The name of a toolbar button, with its keys | reveals information | hold the button; the word is beside the icon where the line has room |
| `src/js/components/MenuParts/PartButton.tsx` | `_hover` | Keeps the color of the button of the open place | styling only | |
| `src/js/components/Block/Container.tsx` | `:hover` | Shows the vertical indent guide of an open block (also on focus within) | styling only | |
| `src/js/components/Reactions/Reactions.tsx` | `tooltip` | Names who reacted; tapping the chip toggles your own reaction | reveals information | hold the chip |
| `src/js/components/ThemePicker/ThemePicker.tsx` | `_hover` | Darkens the edge of a theme | styling only | |
| `src/js/components/Block/Taskbox.tsx` | `:hover` | Previews the check icon on an unselected status menu item | styling only | |
| `src/js/components/Block/Taskbox.tsx` | `_hover` | Removes the status button's hover background | styling only | |
| `src/js/components/Comments/CommentChip.tsx` | `_hover` | Background highlight | styling only | |
| `src/js/components/Comments/Comments.tsx` | `:hover` | Darkens the anchor button in a comment row | styling only | |
| `src/js/components/Comments/Comments.tsx` | `revealOnHover` | A comment's actions | reveals action | under a coarse pointer they always show |
| `src/js/components/Layout/RightSidebar.tsx` | `tooltip` | "Open in main view" and "Remove" labels on two icon buttons | reveals information | hold the button |
| `src/js/components/LinkOffers/LinkOffers.tsx` | `_hover` | Background highlight on an offered link | styling only | |
| `src/js/components/Layout/RightSidebarResizeControl.tsx` | `_hover` | Makes the invisible sidebar resize handle visible; resizing is mouse events only | reveals action | none: the handle resizes with mouse events only |
| `src/js/components/Layout/RightSidebarResizeControl.tsx` | `onMouseMove` | Tracks an ongoing resize drag; does nothing on plain hover | styling only | |
| `src/js/components/Notifications/NotificationItem.tsx` | `_hover` | Background highlight and pointer cursor | styling only | |
| `src/js/components/Notifications/NotificationItem.tsx` | `revealOnHover` | A notification's Archive button | reveals action | under a coarse pointer they always show |
| `src/js/components/PageHistory/HistoryPlayer.tsx` | `_hover` | Play button's background | styling only | |
| `src/js/components/Query/KanbanBoard.tsx` | `_hover` | Card background highlight | styling only | |
| `src/js/components/utils/SimpleTooltip.tsx` | `tooltip` | The shared tooltip wrapper; what it shows depends on each call site, listed in the other rows | reveals information | hold the trigger, or tap one that is not a control |
| `src/js/theme/theme.js` | `_hover` | Background colour in the button and accordion recipes | styling only | |
| `src/js/theme/theme.js` | `:hover` | The `revealOnHover` layer style; the rows that name it say what it shows | reveals action | under a coarse pointer they always show |

## Outside the check

The script does not read native `title` attributes. A finger cannot open one, so
each needs another path:

- Page links (`parse_renderer.cljs`): the title is the link's source. Tapping the
  link opens the page it names.
- Markdown links with a title: editing the block shows the title.
- The `abbr` around text that fails to parse: the title is a parser report for
  developers. The text itself shows, and tapping it edits it.
- Block references (`features/outline/impl/plain.cljs`): the title is the source and the
  breadcrumb. Tapping the reference opens the block, which shows both.
- A type badge (`features/types/impl/typed_block.cljs`): the title repeats what a tap does.
- "Asked when creating" (`features/types/impl/type_schema.cljs`): the title explains
  the label. Tapping switches between the two labels.

No style sheet or `css` prop has a `@media (hover)` rule.
