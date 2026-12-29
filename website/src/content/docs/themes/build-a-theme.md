---
title: Build a theme
description: Make a theme for Athens in one CSS file, and add it in the settings.
sidebar:
  label: Build a theme
---

A theme changes how Athens looks: its colors, typefaces, sizes, shapes, and textures, and where the parts of the menus
are. A theme is one CSS file. It needs no build step and no access to the server.

A theme sets properties that Athens knows, and nothing else. It can move a button, but cannot take one away.

## Choose a theme

Athens comes with six themes:

| Theme | Look |
|---|---|
| **Nameplate** | The menus take the color of the graph, and the open row leads into the page. This is the default. |
| **Folio** | An open book of warm paper: the page at the left, and what links to it at the right. |
| **Pebble** | Soft and round. The page floats on a pale sky, over a round bar with the menus. |
| **Hi-Fi** | A metal case with screws, and the page is its display. The buttons are in a bar at the bottom. |
| **Console** | One size of one typeface, and the title is a bar. The menus are at the top, with your shortcuts as tabs. In the dark mode, amber on black. |
| **Index** | Black on white. Lines divide the page, and the title is heavy. The menus are at the top, with your shortcuts as tabs. |

To choose one, open the menu at your name, select **Settings**, and go to **Browser preferences**.
The choice holds for this browser only. Each theme has a light and a dark mode, which you switch
with **Dark mode**.

## Make your first theme

1. Create a file with the name `sea.css`:

   ```css title="sea.css"
   :root {
     --athens-name: "Sea";
     --athens-menu: #cfe6ea;
     --athens-accent: #00616e;
     --athens-link: #00616e;
     --athens-corner: 1rem;
   }

   .dark {
     --athens-menu: #12343a;
     --athens-link: #7fd3df;
   }
   ```

2. In Athens, go to **Settings** > **Browser preferences** and select **Add a theme…**.
3. Select the file. Athens shows the theme immediately.
4. Change the file, and add it again. A theme that you add under the same name replaces the one
   before it.

`:root` holds the properties of both modes. `.dark` holds what is different in the dark mode. What you
leave out comes from Nameplate, so a theme can be as small as one property.

For the list of properties, see [Theme properties](/athens/themes/properties/).

## Start from another theme

The themes of Athens are files like yours. To start from one:

1. Choose the theme in **Settings** > **Browser preferences**.
2. Select **Save a copy**.
3. Change `--athens-name` in the file, and then the other properties.

Nameplate sets every property, so a copy of it shows you all that you can change. You can also read
the files
[on GitHub](https://github.com/ww-daniel-mora/athens/tree/main/src/cljs/athens/features/themes/impl).

## Try values in the browser

You can see a change before you put it in the file:

1. Open the developer tools of your browser, and select the `<html>` element.
2. In the list of styles, find the rule `:root` with the `--athens` properties.
3. Change a value. Athens follows as you type.
4. Copy the values that you like to your file. The browser forgets them when you reload the page.

## Use the color of the graph

`--graph-color` is the color of the graph that is open. Your theme can use it, but cannot set it:

```css
:root {
  --athens-menu: color-mix(in srgb, var(--graph-color) 17%, white);
  --athens-accent: var(--graph-color);
}
```

A property can also use another one, such as `var(--athens-page)`.

## Add a typeface

A theme can name any typeface that is installed on the device. These come with Athens:

| Kind | Typefaces |
|---|---|
| Without serifs | `"Commissioner"`, `"Archivo"`, `"Nunito"`, `"Chakra Petch"` |
| With serifs | `"Newsreader"`, `"EB Garamond"` |
| All letters of one width | `"JetBrains Mono"`, `"Doto"` |

A browser gets a typeface only when a theme uses it.

To bring your own, put it in the file as a data URL:

```css
@font-face {
  font-family: "My Typeface";
  src: url("data:font/woff2;base64,d09GMgAB...") format("woff2");
}

:root {
  --athens-font: "My Typeface", system-ui, sans-serif;
}
```

To make the text of a data URL from a file, run this command:

```shell
base64 -w 0 my-typeface.woff2
```

On macOS, use `base64 -i my-typeface.woff2`.

## Change the shape

On a computer, the menu and the page can be panels with space around them:

```css
:root {
  --athens-gap: 20px;
  --athens-backdrop: #ff5a36;
  --athens-panel-corner: 22px;
  --athens-panel-edge: 3px;
  --athens-panel-edge-color: #111;
  --athens-panel-shadow: 8px 8px 0 #111;
  --athens-title-size: 4rem;
}
```

For the lengths of the text, use `rem`. Then the text follows the size that people set in their browser.

## Move the menus

The menus are made of parts, such as **Daily Notes**, your shortcuts, and **Dictate**. A theme says where each part is:
at the left, in one of two lines at the top, in a bar at the bottom, or behind a **Menu** button.

This theme has no menu at the left. The shortcuts are tabs at the top, and a round bar at the bottom has the rest:

```css title="tabs-and-bar.css"
:root {
  --athens-name: "Tabs and bar";

  --athens-place-graph: top;
  --athens-place-tools: top;
  --athens-place-shortcuts: second;

  --athens-place-days: bottom;
  --athens-place-find: bottom;
  --athens-place-dictate: bottom;
  --athens-place-notifications: bottom;

  --athens-place-pages: menu;
  --athens-place-map: menu;
  --athens-place-tasks: menu;
  --athens-place-account: menu;

  --athens-bar-width: auto;
  --athens-bar-gap: 1rem;
  --athens-bar-corner: 2rem;
}
```

You can also move one part only. With this line, the default menus stay, and **Dictate** gets a bar at the bottom:

```css
:root {
  --athens-place-dictate: bottom;
}
```

Athens sets the order of the parts in a place, and shows icons where words have no room. A phone keeps its own
menus. For all parts and places, see
[Where the parts of the menus are](/athens/themes/properties/#where-the-parts-of-the-menus-are).

### Put the references beside the page

With this line, a wide screen shows a page and what links to it next to each other:

```css
:root {
  --athens-place-references: beside;
}
```

`--athens-page-fold` draws the fold between the two.

## Add a texture

The properties with a name that ends in `-image` take a gradient or a picture. A gradient is small and stays sharp:

```css
:root {
  --athens-menu-image: linear-gradient(90deg, #464a63, #292c3d);
  --athens-page-image: repeating-linear-gradient(0deg, rgb(0 0 0 / 3%) 0 1px, transparent 1px 3px);
}
```

Like a typeface, a picture goes in the file as a data URL.

## Draw your own bullets and frames

A bullet is the shape of a picture, filled with `--athens-bullet-color`. After the picture, say where it is and how
large. `--athens-bullet-closed` is for a block with hidden blocks inside:

```css
:root {
  --athens-bullet: url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 14 14'%3E%3Cpath d='M4 4h6v6H4z'/%3E%3C/svg%3E") center / contain no-repeat;
  --athens-bullet-color: #ff5a36;
}
```

In an SVG picture, write `%3C` for `<`, `%3E` for `>`, and `%23` for `#`.

A frame is a picture that the browser cuts in nine parts, so that the corners keep their shape. `16` is where it cuts,
and `16px` is how wide the frame is. `--athens-panel-edge` makes room for it:

```css
:root {
  --athens-panel-edge: 16px;
  --athens-menu-frame: url("data:image/svg+xml,...") 16 / 16px stretch;
}
```

[Hi-Fi](https://github.com/ww-daniel-mora/athens/blob/main/src/cljs/athens/features/themes/impl/hi_fi.css) has both.

## Change links and tags

```css
:root {
  /* A marker over the words, and no brackets */
  --athens-link-fill: #ffe08a;
  --athens-link-padding: 0 0.3em;
  --athens-bracket-size: 0;

  /* Tags in a box */
  --athens-tag-edge: 1px solid;
  --athens-tag-padding: 0 0.5em;
}
```

## Keep it easy to read

Athens does not check the colors of your theme. Look at these points yourself:

- Text needs a contrast of at least 4.5 to 1 with what is behind it. The color picker in the
  developer tools of Chrome and Firefox shows this number.
- Check `--athens-text` and `--athens-text-quiet` on the page, on cards, and in popups. Check
  `--athens-menu-text` on the menu, and `--athens-accent-text` on the accent.
- Keep `--athens-focus` easy to see on every surface. It shows people who use a keyboard where they
  are.
- Look at both modes, and at a phone.

## What a theme cannot do

Athens reads the file before it shows it, and refuses a file that has something else in it. The message says what to
change. These are the rules:

- A theme sets the [known properties](/athens/themes/properties/), in `:root` and `.dark`. It has no other selectors.
- A theme can have `@font-face` rules. It has no other rules that start with `@`.
- Typefaces and pictures are in the file. A theme loads nothing from other sites, so nobody
  sees who uses it.
- A theme does not use `!important` or a backslash.
- The file has at most 1 MB.

These rules make a theme from someone else safe to add. They also keep your theme working when
Athens changes.

## Share a theme

Send the file to someone, and they add it in the same way. Your browser keeps the themes that you add. They
do not go to the server, so you add them in each browser that you use.

## Leave a theme that you cannot read

Add `?theme=default` to the address of Athens, before any `#`:

```text
https://athens.example.com/?theme=default
```

Athens goes back to Nameplate. Your themes are still in the settings, where you can remove them.
