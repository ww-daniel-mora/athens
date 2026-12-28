# Mobile bottom bars

How the editing bar and the navigation bar look.

`mobile-bars.pen` is the review source. Every PNG here is exported from it,
in light and dark (`-light` / `-dark`).

Built differently since: the navigation bar shows icons of 24 px in a bar of 48 px. The button
at its end or a swipe up shows the words, in a bar of 56 px that covers the page a little. On a
device that is new to Athens they are there until someone closes them. The icons are those of
[Tabler](https://tabler.io/icons).

## What is real and what is drawn

- The page behind the bars is a real phone screenshot from
  `test/visual/surfaces.spec.ts-snapshots/`, copied into `context/`. The top
  toolbar's hamburger and bell are painted out, because the bottom bar takes
  over both.
- The raw block text and caret in the editing frames are drawn over that
  screenshot.
- The keyboard, the Firefox address bar and the gesture pill are
  placeholders. Their colours are not Athens tokens, and their sizes (300px
  keyboard, 56px address bar, 24px inset) are assumptions, not measurements
  from a phone.
- Font is Roboto, which the app's system stack resolves to on Android.

## Images

| File | Shows |
|---|---|
| `01-reading` | Nested blocks with the navigation bar. No item is active on an ordinary page. |
| `02-unread-3-today` | Today's daily note: Today is active, 3 unread. |
| `03-unread-99` | 99+ unread. |
| `04-editing` | A focused block, keyboard up, editing bar on the keyboard. Indent is disabled (only child) and redo is disabled (nothing to redo). |
| `05-swap` | Before and after focusing a block, with the motion note. |
| `06-nav-states` | Navigation bar: default, active, pressed, focus ring, disabled, counts, notifications flag off, 320px. |
| `07-editing-states` | Editing bar: default, pressed, disabled, focus ring, two typical mixes, 320px. |
| `08-firefox-bar` | A browser address bar below the navigation bar. |
| `09-safe-area` | 24px bottom safe-area inset under the navigation bar. |

Frames 01 to 04, 08 and 09 are 412×915 at 1x. The swap and state sheets are
exported at 2x.

## Measurements

CSS pixels. Spacing values are on Chakra's default 4px scale.

| | Navigation bar | Editing bar |
|---|---|---|
| Height | 56, plus `env(safe-area-inset-bottom)` | 48 |
| Position | fixed, bottom 0, below `md` | fixed, bottom `--keyboard-inset`, coarse pointer |
| Items | 4, equal width: 103 at 412, 80 at 320; full bar height | 7, equal width: 58 at 412, 45 at 320; full bar height |
| Gap between items | 0 | 0; three 1×24 dividers between groups |
| Icon | 20 | 24 |
| Label | `xs` 12, line 16; medium, bold when active | none; `[[` and `/` are 18 semibold text |
| Vertical layout | icon at y 9, label at y 35 | centred |
| Active mark | 56×28 pill at y 5, radius `md` (8) | none |
| Pressed | item inset 4 sides, 3 top, radius `md` | item inset 4, radius `md` |
| Focus ring | 3px inset, radius `md` | same |
| Top edge | 1px border | 1px border |

Badge: height 16, minimum width 16, 4px side padding, radius `sm` (4), `2xs`
(10) semibold. Its left edge is 3px right of the icon's centre and its top is
3px below the bar's top. Hidden at zero; `99+` above 99.

The safe-area padding goes under the items, inside the bar, in the bar's
colour. It does not apply to the editing bar while the keyboard is up.

## Colour tokens

| Part | Token |
|---|---|
| Bar background (both) | `background.upper` |
| Top border, group dividers | `separator.divider` |
| Navigation: inactive icon and label | `foreground.secondary` |
| Navigation: active icon and label | `foreground.primary` |
| Navigation: active pill | `interaction.surface.hover` |
| Editing: enabled icon and text | `foreground.primary` |
| Disabled | `foreground.tertiary` |
| Pressed (both) | `interaction.surface.active` |
| Focus ring | `focusInset` shadow |
| Badge | `gold` with `goldContrast` text, as on today's toolbar bell |

No new token is needed.

## Icons

All from `src/js/components/Icons/Icons.tsx`.

| Button | Icon |
|---|---|
| Today | `CalendarNowIcon` (the `/Today` command's icon) |
| Search | `SearchIcon` |
| Notifications | `BellIcon` |
| Menu | `MenuIcon` |
| Outdent, indent | `OutdentIcon`, `IndentIcon` (the images show plain arrows) |
| Undo, redo | `ArrowAngleUpLeftIcon`, `ArrowAngleUpRightIcon` |
| `[[`, `/` | text |
| Hide keyboard | `ChevronDownIcon` |

Outdent and indent have icons of their own, lines of text with a small arrow,
because plain arrows do not read clearly. Athens has no hide-keyboard glyph; a
chevron is used.

## Motion

- Focus a block: the navigation bar is removed at once. The editing bar fades
  in over 150ms (Chakra `fast`), `ease-out`, already at the keyboard inset.
- Leave the block: the editing bar is removed at once. The navigation bar
  fades in over 150ms, `ease-out`.
- Neither bar slides. The editing bar's position follows the keyboard.
- Moving between blocks keeps the editing bar. Drive the swap from "a block
  is being edited", not from raw DOM focus and blur, and use no timer.
- `prefers-reduced-motion`: both swaps are instant.
- Pressed backgrounds appear with no transition.

## Behaviour

- A button that can do nothing is dimmed: outdent at the top level, indent
  without a block above, undo and redo with nothing to take back.
- Every button has a name, also those that show only an icon. The bell's name
  says how many are unread. The navigation bar marks the active item with
  `aria-current`.
- The editing bar never takes the focus from the block.
- Below `md` the top toolbar has the avatars of the others online, the overflow
  menu and, on scroll, the page title.
