---
title: Theme properties
description: Reference of the CSS properties that a theme for Athens can set.
---

A theme sets these properties in `:root`, and the differences for the dark mode in `.dark`. All are optional. What a
theme leaves out comes from Nameplate. For the steps, see [Build a theme](/athens/themes/build-a-theme/).

## Name

| Property | What it sets | Value |
|---|---|---|
| `--athens-name` | The name in the settings. The default is the name of the file. | Text in quotes |

## Surfaces

| Property | What it sets | Value |
|---|---|---|
| `--athens-page` | The page that you write on | Color |
| `--athens-page-image` | A texture on the page | Image or `none` |
| `--athens-menu` | The menus at the sides, and the bars of a phone | Color |
| `--athens-menu-image` | A texture on the menus | Image or `none` |
| `--athens-line` | The line at the top of the page, after you scroll | Color |
| `--athens-line-at-top` | The same line, while you are at the top of the page | Color |
| `--athens-line-image` | A texture on that line | Image or `none` |
| `--athens-card` | Cards, dialogs, and the pages that you keep open | Color |
| `--athens-raised` | Parts on top of a card | Color |
| `--athens-sunken` | Parts that look recessed, such as code and the columns of a board | Color |
| `--athens-popup` | Menus that open, and messages | Color |

## Words

| Property | What it sets | Value |
|---|---|---|
| `--athens-text` | Text | Color |
| `--athens-text-quiet` | Labels and notes | Color |
| `--athens-text-faint` | Decorative marks, such as the brackets of a link | Color |
| `--athens-link` | Links | Color |
| `--athens-menu-text` | Text on the menus | Color |
| `--athens-menu-text-quiet` | Labels on the menus | Color |
| `--athens-line-text` | Text on the line at the top of the page | Color |
| `--athens-line-text-quiet` | Labels on that line | Color |

## Edges

| Property | What it sets | Value |
|---|---|---|
| `--athens-divider` | Lines between parts | Color |
| `--athens-border` | The border of small windows, such as the dictation bar | Color |
| `--athens-menu-edge` | The edge of the left menu. For no edge, use `0 0 transparent`. | Shadow |
| `--athens-popup-shadow` | The edge of popups | Shadow or `none` |
| `--athens-dialog-shadow` | The edge of dialogs | Shadow or `none` |

## Buttons and rows

| Property | What it sets | Value |
|---|---|---|
| `--athens-fill` | A quiet button | Color |
| `--athens-hover` | A button or row under the pointer | Color |
| `--athens-press` | A button that is pressed or switched on | Color |
| `--athens-button-image` | A texture on buttons | Image or `none` |
| `--athens-button-shadow` | The edge of buttons, such as a bevel | Shadow or `none` |
| `--athens-current` | The row of the open page in the left menu | Color |
| `--athens-current-text` | The text of that row | Color |
| `--athens-current-shadow` | The edge of that row, such as a bar at its start | Shadow or `none` |
| `--athens-current-corner` | The corners of that row | One to four lengths |
| `--athens-current-end` | The space between that row and the page. With `0px` it touches the page. | Length with a unit |
| `--athens-current-curve` | The curves where that row meets the page | Length with a unit |
| `--athens-accent` | The **Dictate** button | Color |
| `--athens-accent-text` | The text on that button | Color |
| `--athens-focus` | The ring around the part that has the keyboard focus | Color |

## Status colors

| Property | What it sets | Value |
|---|---|---|
| `--athens-badge` | The badge for something new | Color |
| `--athens-badge-text` | The text on a badge | Color |
| `--athens-alert` | A running recording and other alerts | Color |
| `--athens-highlight` | Highlighted text | Color |
| `--athens-highlight-text` | The letters of highlighted text | Color |
| `--athens-error` | Errors | Color |
| `--athens-warning` | Warnings | Color |
| `--athens-success` | Success | Color |
| `--athens-info` | Information | Color |

On a button that is filled with the link color or a status color, the text has the color of `--athens-page`.

## Typefaces and corners

| Property | What it sets | Value |
|---|---|---|
| `--athens-font` | The typeface of text | List of typefaces |
| `--athens-font-title` | The typeface of titles | List of typefaces |
| `--athens-font-code` | The typeface of code | List of typefaces |
| `--athens-title-weight` | The weight of page titles | `100` to `900` |
| `--athens-title-spacing` | The space between the letters of page titles | Length or `normal` |
| `--athens-title-variation` | The axes of a variable typeface in page titles, such as `"wdth" 80` | Variation settings or `normal` |
| `--athens-corner-small` | Small corners, such as those of a menu row | Length |
| `--athens-corner` | Corners of buttons, cards, and popups | Length |
| `--athens-corner-large` | Corners of large parts, such as a board | Length |
| `--athens-icon-weight` | The width of the lines in icons | Number, such as `2` |

## Size and spacing

| Property | What it sets | Value |
|---|---|---|
| `--athens-text-size` | The size of the text of a page | Length, best in `rem` |
| `--athens-text-line` | The height of a line of that text | Number, such as `1.5` |
| `--athens-block-gap` | The space between blocks | Length |
| `--athens-page-width` | The maximum width of a page | Length or `none` |
| `--athens-page-margin` | The position of a narrow page: `0` for the start, `auto` for the middle | `0` or `auto` |
| `--athens-page-fold` | The space between the page and the references beside it, such as the shadow of a fold | Gradient or `none` |
| `--athens-font-menu` | The typeface of the menus | List of typefaces |
| `--athens-menu-size` | The size of the text in the left menu | Length, best in `rem` |
| `--athens-title-size` | The size of page titles. Long titles shrink to fit. | Length, best in `rem` |
| `--athens-title-style` | Upright or italic titles | `normal` or `italic` |
| `--athens-title-case` | Titles in capitals. This doesn't change the text itself. | `none` or `uppercase` |
| `--athens-title-align` | The alignment of titles | `start` or `center` |
| `--athens-title-color` | The color of page titles | Color |
| `--athens-title-fill` | The background of a title | Color |
| `--athens-title-edge` | The line around a title | Border, such as `1px solid` |
| `--athens-title-padding` | The space inside that line | One to four lengths |
| `--athens-title-rule` | A drawing under a title | Color, image, or `none` |
| `--athens-title-rule-height` | The height of that drawing | Length with a unit |
| `--athens-label-case` | Labels such as **Shortcuts** in capitals | `none` or `uppercase` |
| `--athens-label-spacing` | The space between the letters of labels | Length or `normal` |

## Shape

On a screen that is at least 768 pixels wide, the menu, the page, and what you keep open beside it are panels. These
properties do nothing on a phone.

| Property | What it sets | Value |
|---|---|---|
| `--athens-gap` | The space around the panels, at most `3rem` | Length with a unit |
| `--athens-backdrop` | The background of that space | Color |
| `--athens-backdrop-image` | A texture in that space | Image or `none` |
| `--athens-panel-corner` | The corners of the panels | Length with a unit |
| `--athens-panel-edge` | The width of the line around the panels, at most `2rem` | Length with a unit |
| `--athens-panel-edge-color` | The color of that line | Color |
| `--athens-menu-frame` | A picture on the edge of the menu and of what you keep open | `border-image` value or `none` |
| `--athens-page-frame` | A picture on the edge of the page | `border-image` value or `none` |
| `--athens-panel-shadow` | The shadow of the panels. For no shadow, use `0 0 transparent`. | Shadow |

These work on every screen:

| Property | What it sets | Value |
|---|---|---|
| `--athens-card-edge` | The line around a page that you keep open | Border, such as `1px solid` |
| `--athens-card-shadow` | The shadow of that page | Shadow or `none` |
| `--athens-button-edge` | The line around the buttons at the top of the page | Border |
| `--athens-icon-ends` | The ends of the lines in icons | `round` or `square` |

## Where the parts of the menus are

These work on a screen that is at least 768 pixels wide. Phones keep their own menus. Set them only in `:root`, because
they apply to both modes.

| Property | The part | Places |
|---|---|---|
| `--athens-place-graph` | The name of the graph, with the menu behind it | `left`, `top`, `bottom` |
| `--athens-place-find` | **Search** | All |
| `--athens-place-days` | **Daily Notes** | All |
| `--athens-place-pages` | **All Pages** | All |
| `--athens-place-map` | **Graph view** | All |
| `--athens-place-notifications` | **Notifications** | All |
| `--athens-place-shortcuts` | Your shortcuts | All |
| `--athens-place-tasks` | The queries that you pinned | All |
| `--athens-place-tools` | Who is on the page, and the pages that you keep open | `top`, `second`, `bottom` |
| `--athens-place-dictate` | **Dictate** | `top`, `second`, `bottom` |
| `--athens-place-references` | What links to the page | `below`, `beside` |

The places are:

| Place | Where it is | What a part looks like there |
|---|---|---|
| `left` | The menu on the left | A row |
| `top` | The line at the top | A word, or an icon where there is no room for words |
| `second` | The line under it | The same. Shortcuts are tabs. |
| `bottom` | A bar at the bottom | An icon over a word. **Dictate** is the largest part. |
| `menu` | The menu behind the name of the graph | A row |

With `below`, the linked and unlinked references are under the page. With `beside`, they are to the right of it if the
screen is wide enough.

If any part other than the name of the graph is on the left, the menu there is always open, and the parts with `menu` move
into it. The name of the graph is then at the top of it and opens the list of your graphs. **Settings**, **Dark mode**, and
**Help** are at the bottom. Athens ignores `--athens-place-account`, which older themes set.

| Property | What it sets | Value |
|---|---|---|
| `--athens-bar-width` | The width of the bar at the bottom: `auto` for what its parts need, `100%` for the whole screen | `auto` or length |
| `--athens-bar-gap` | The space around that bar, at most `3rem` | Length with a unit |
| `--athens-bar-corner` | Its corners | Length with a unit |

## Marks in the text

| Property | What it sets | Value |
|---|---|---|
| `--athens-bullet` | The shape of a bullet | Image, place, and size, as for `mask` |
| `--athens-bullet-closed` | The shape of the bullet of a block with hidden blocks | The same |
| `--athens-bullet-color` | The color of bullets | Color |
| `--athens-guide` | The line beside the blocks inside a block | Color or image |
| `--athens-guide-width` | The width of that line | Length |
| `--athens-guide-rest` | The opacity of the line while the pointer is elsewhere | `0` to `1` |
| `--athens-link-text` | The words of a link in the text | Color |
| `--athens-link-fill` | The background of a link | Color |
| `--athens-link-line` | A line under a link | Such as `underline 1px`, or `none` |
| `--athens-link-weight` | The weight of links | `100` to `900`, or `inherit` |
| `--athens-link-padding` | The space around the words of a link | One to four lengths |
| `--athens-link-corner` | The corners of that background | Length |
| `--athens-bracket` | The color of the brackets of a link | Color |
| `--athens-bracket-size` | The size of the brackets. `0` hides them until you edit the block. | Length |
| `--athens-tag-text` | The words of a tag | Color or `inherit` |
| `--athens-tag-fill` | The background of a tag | Color |
| `--athens-tag-edge` | The line around a tag | Border |
| `--athens-tag-corner` | The corners of a tag | Length |
| `--athens-tag-padding` | The space inside a tag | One to four lengths |
| `--athens-tag-size` | The size of the text of a tag | Length, best in `em`, or `inherit` |
| `--athens-check-edge` | The width of the line of a checkbox | Length with a unit |
| `--athens-check-corner` | The corners of a checkbox | Length |

## The color of the graph

`--graph-color` holds the color of the open graph. A theme can use it, but can't set it.

## Functions

A value can use these functions: `var`, `calc`, `min`, `max`, `clamp`, `rgb`, `rgba`, `hsl`, `hsla`, `hwb`, `lab`,
`lch`, `oklab`, `oklch`, `color`, `color-mix`, and the functions for gradients. `url` takes a data URL only.
