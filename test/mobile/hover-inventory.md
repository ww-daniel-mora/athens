# Hover inventory

Every hover site in `src/js` and `src/cljs`, for principle P6 in
`MOBILE_EXPERIENCE_PLAN.md`. `scripts/check-input-signals.sh` fails when a
file + signal pair in source has no row here, or a row matches nothing.

- **Classification** is `styling only`, `reveals action` or
  `reveals information`.
- **Tap equivalent** (for the two `reveals` classes) is the tap path read from
  the code, `none`, or `unverified`. `none` rows are the input to ticket M3-3.
  Nothing here was checked on a device.
- `tooltip` means a `SimpleTooltip` or `Tooltip.Root`, which opens on hover.
  Native `title` attributes are not tracked.
- One file + signal can have several rows. Do not use `|` inside a cell.

| File | Signal | What hover does | Classification | Tap equivalent |
|---|---|---|---|---|
| `src/cljs/athens/autosize.cljs` | `on-mouse-enter` | Passes the block editor's drag-select handler through to the textarea (see the `editor.cljs` row) | reveals action | none |
| `src/cljs/athens/autosize.cljs` | `onMouseEnter` | Same pass-through, React prop name | reveals action | none |
| `src/cljs/athens/parse_renderer.cljs` | `_hover` | Keeps a hashtag from being underlined | styling only | |
| `src/cljs/athens/self_hosted/presence/views.cljs` | `tooltip` | Names everyone on a block; the avatar stack shows only one | reveals information | none |
| `src/cljs/athens/types/default/view.cljs` | `_hover` | Background and underline change on a block reference | styling only | |
| `src/cljs/athens/views/athena.cljs` | `_hover` | Suppresses the hover background on search results | styling only | |
| `src/cljs/athens/views/athena.cljs` | `onMouseMove` | Moves the selected search result to the one under the pointer; tapping a result opens it directly | styling only | |
| `src/cljs/athens/views/blocks/core.cljs` | `onMouseOver` | Shows the collapse toggle of the hovered block | reveals action | tap the block's text to edit it, which shows the toggle, then tap the toggle |
| `src/cljs/athens/views/blocks/core.cljs` | `onMouseOver` | Mounts the hovered block's textarea so a click lands in it | reveals action | tap the block's text, which starts editing |
| `src/cljs/athens/views/blocks/core.cljs` | `onMouseLeave` | Hides the toggle and textarea again | styling only | |
| `src/cljs/athens/views/blocks/editor.cljs` | `on-mouse-enter` | With the mouse button held, extends a multi-block selection to this block | reveals action | none |
| `src/cljs/athens/views/blocks/reactions.cljs` | `tooltip` | "React with X" on each quick-reaction menu item; no shortcut text is passed | reveals information | the menu item itself shows the emoji; the tooltip adds nothing else |
| `src/cljs/athens/views/comments/inline.cljs` | `:hover` | Shows the thread's Resolve / Reopen and Unfollow buttons (invisible but still hit-testable without hover; focus inside also shows them) | reveals action | none |
| `src/cljs/athens/views/comments/inline.cljs` | `:hover` | Hides the divider under the thread disclosure row | styling only | |
| `src/cljs/athens/views/pages/graph.cljs` | `onNodeHover` | Highlights the nodes linked to the hovered node | reveals information | tap the node, which highlights them and shows its title; a second tap opens the page |
| `src/js/components/AppToolbar/AppToolbar.tsx` | `tooltip` | Text label of each icon-only secondary toolbar button | reveals information | below 900px the overflow menu shows icon and label; at 900px and wider none |
| `src/js/components/Block/Container.tsx` | `:hover` | Shows the vertical indent guide of an open block (also on focus within) | styling only | |
| `src/js/components/Block/Reactions.tsx` | `tooltip` | Names who reacted; tapping the chip toggles your own reaction | reveals information | none |
| `src/js/components/Block/Taskbox.tsx` | `:hover` | Previews the check icon on an unselected status menu item | styling only | |
| `src/js/components/Block/Taskbox.tsx` | `_hover` | Removes the status button's hover background | styling only | |
| `src/js/components/Comments/CommentChip.tsx` | `_hover` | Background highlight | styling only | |
| `src/js/components/Comments/Comments.tsx` | `:hover` | Shows a comment's "Comment actions" ellipsis | reveals action | long-press the comment row, which opens the same menu |
| `src/js/components/Comments/Comments.tsx` | `:hover` | Darkens the anchor button in a comment row | styling only | |
| `src/js/components/Layout/RightSidebar.tsx` | `tooltip` | "Open" and "Remove from Sidebar" labels on two icon buttons | reveals information | none |
| `src/js/components/Layout/RightSidebarResizeControl.tsx` | `_hover` | Makes the invisible sidebar resize handle visible; resizing is mouse events only | reveals action | none |
| `src/js/components/Layout/RightSidebarResizeControl.tsx` | `onMouseMove` | Tracks an ongoing resize drag; does nothing on plain hover | styling only | |
| `src/js/components/Notifications/NotificationItem.tsx` | `:hover` | Shows the Archive button | reveals action | long-press the notification, then Archive in the context menu |
| `src/js/components/Notifications/NotificationItem.tsx` | `_hover` | Background highlight and pointer cursor | styling only | |
| `src/js/components/PresenceDetails/PresenceDetails.tsx` | `_hover` | Background highlight on the presence button | styling only | |
| `src/js/components/PresenceDetails/PresenceDetails.tsx` | `onMouseEnter` | Opens the "N members online" tooltip | reveals information | tap the avatars; the menu lists the other members by name (no count) |
| `src/js/components/PresenceDetails/PresenceDetails.tsx` | `onMouseLeave` | Closes that tooltip | styling only | |
| `src/js/components/PresenceDetails/PresenceDetails.tsx` | `tooltip` | "N members online" | reveals information | tap the avatars; the menu lists the other members by name (no count) |
| `src/js/components/Query/KanbanBoard.tsx` | `_hover` | Card background highlight | styling only | |
| `src/js/components/Time/TimeSlider.tsx` | `onMouseEnter` | Shows the dates at both slider thumbs | reveals information | unverified |
| `src/js/components/Time/TimeSlider.tsx` | `onMouseLeave` | Hides those dates | styling only | |
| `src/js/components/Time/TimeSlider.tsx` | `tooltip` | The date tooltips on both thumbs | reveals information | unverified |
| `src/js/components/utils/SimpleTooltip.tsx` | `tooltip` | The shared tooltip wrapper; what it shows depends on each call site, listed in the other rows | reveals information | none |
| `src/js/components/utils/mapActionsToMenuList.tsx` | `tooltip` | Optional tooltip on a menu action; no caller passes `tooltip` today, so nothing is hidden | reveals information | none |
| `src/js/theme/theme.js` | `_hover` | Background colour in the button and accordion recipes | styling only | |
