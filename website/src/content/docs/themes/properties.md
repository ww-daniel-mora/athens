---
title: Theme properties
description: Reference of the CSS properties that a theme for Athens can set.
---

A theme sets these properties in `:root`, and in `.dark` for what is different in the dark mode.
All are optional. What a theme leaves out comes from Nameplate. For the steps, see
[Build a theme](/athens/themes/build-a-theme/).

The names say what a property is for, not what it looks like.

## Name

| Property | What it sets | Value |
|---|---|---|
| `--athens-name` | The name in the settings. Without it, the theme has the name of the file. | Text in quotes |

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
| `--athens-card` | Cards, dialogs, and the pages in the right sidebar | Color |
| `--athens-raised` | What lies on a card | Color |
| `--athens-sunken` | What lies below the page, such as code and the columns of a board | Color |
| `--athens-popup` | Menus that open, and messages | Color |

## Words

| Property | What it sets | Value |
|---|---|---|
| `--athens-text` | Text | Color |
| `--athens-text-quiet` | Labels and notes | Color |
| `--athens-text-faint` | Marks that nobody has to read, such as the brackets of a link | Color |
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
| `--athens-menu-edge` | The edge of the left menu | Shadow or `none` |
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
| `--athens-focus` | The ring around what the keyboard is on | Color |

## Signs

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

Text on a filled button in the color of a link or a sign has the color of `--athens-page`.

## Letters and corners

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

## Properties that you can use

| Property | What it holds |
|---|---|
| `--graph-color` | The color of the graph that is open |

## Functions

A value can use these functions: `var`, `calc`, `min`, `max`, `clamp`, `rgb`, `rgba`, `hsl`, `hsla`, `hwb`, `lab`,
`lch`, `oklab`, `oklch`, `color`, `color-mix`, and the functions for gradients. `url` takes a data URL only.
