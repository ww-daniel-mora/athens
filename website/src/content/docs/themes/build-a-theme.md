---
title: Build a theme
description: Make a theme for Athens in one CSS file, and add it in the settings.
sidebar:
  label: Build a theme
---

A theme changes how Athens looks: its colors, typefaces, corners, shadows, and textures. A theme is
one CSS file. It needs no build step and no access to the server.

A theme cannot move or hide a part of Athens. Every button stays where it is, so you find your way
in any theme.

## Choose a theme

Athens comes with four themes:

| Theme | Look |
|---|---|
| **Nameplate** | The menus take the color of the graph, and the open row leads into the page. This is the default. |
| **Classic** | Quiet grey, with the letters of your system. |
| **Index** | Black on white with thin lines and no corners. |
| **Hi-Fi** | The metal and the green display of a music player from 1998. |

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

These typefaces come with Athens, and a theme can name them: `"Commissioner"` and `"Archivo"`. A theme can
also name any typeface that is installed on the device.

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

## Add a texture

`--athens-page-image`, `--athens-menu-image`, `--athens-line-image`, and `--athens-button-image` take a
gradient or a picture. A gradient is small and stays sharp:

```css
:root {
  --athens-menu-image: linear-gradient(90deg, #464a63, #292c3d);
  --athens-page-image: repeating-linear-gradient(0deg, rgb(0 0 0 / 3%) 0 1px, transparent 1px 3px);
}
```

Like a typeface, a picture goes in the file as a data URL.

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
