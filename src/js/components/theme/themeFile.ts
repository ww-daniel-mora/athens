const anywhere = ['left', 'top', 'second', 'bottom', 'menu'];
const inSight = ['top', 'second', 'bottom'];

/**
 * The parts of the menus, and the places that each can have on a wide screen: the left menu,
 * the line at the top, the line under it, the bar at the bottom, or the menu behind the
 * button `graph`. What links to a page is under the page or beside it.
 */
const partPlaces = {
  // The button of the menu.
  graph: anywhere,
  find: anywhere,
  days: anywhere,
  pages: anywhere,
  map: anywhere,
  notifications: anywhere,
  shortcuts: anywhere,
  tasks: anywhere,
  tools: inSight,
  // Nobody has to look for the microphone.
  dictate: inSight,
  references: ['below', 'beside'],
};

export type Part = keyof typeof partPlaces;
export type Place = 'left' | 'top' | 'second' | 'bottom' | 'menu' | 'below' | 'beside';

/**
 * A theme is a CSS file. It sets the properties below, in `:root` for both modes and in
 * `.dark` for the dark one, and may bring its own typefaces. It can set nothing else,
 * so that a theme cannot hide or read anything, and keeps working when the app
 * changes. What it leaves out comes from the default theme.
 *
 * The page about themes on the website has the same list; scripts/check-theme-docs.mjs
 * compares them.
 */
export const themeProperties = [
  'name',
  // Surfaces
  'page', 'page-image', 'menu', 'menu-image', 'line', 'line-at-top', 'line-image', 'card', 'raised', 'sunken', 'popup',
  // Words
  'text', 'text-quiet', 'text-faint', 'link', 'menu-text', 'menu-text-quiet', 'line-text', 'line-text-quiet',
  // Edges
  'divider', 'border', 'menu-edge', 'popup-shadow', 'dialog-shadow',
  // Buttons and rows
  'fill', 'hover', 'press', 'button-image', 'button-shadow', 'current', 'current-text', 'current-shadow',
  'current-corner', 'current-end', 'current-curve', 'accent', 'accent-text', 'focus',
  // Signs
  'badge', 'badge-text', 'alert', 'highlight', 'highlight-text', 'error', 'warning', 'success', 'info',
  // Letters and corners
  'font', 'font-title', 'font-code', 'title-weight', 'title-spacing', 'title-variation',
  'corner-small', 'corner', 'corner-large', 'icon-weight',
  // Size and rhythm
  'text-size', 'text-line', 'block-gap', 'page-width', 'page-margin', 'page-fold', 'font-menu', 'menu-size',
  'title-size', 'title-style', 'title-case', 'title-align', 'title-color', 'title-rule', 'title-rule-height',
  'title-fill', 'title-edge', 'title-padding', 'label-case', 'label-spacing',
  // Shape
  'gap', 'backdrop', 'backdrop-image', 'panel-corner', 'panel-edge', 'panel-edge-color', 'panel-shadow',
  'menu-frame', 'page-frame', 'card-edge', 'card-shadow', 'button-edge', 'icon-ends',
  // Marks in the text
  'bullet', 'bullet-closed', 'bullet-color', 'guide', 'guide-width', 'guide-rest',
  'link-text', 'link-fill', 'link-line', 'link-weight', 'link-padding', 'link-corner', 'bracket', 'bracket-size',
  'tag-text', 'tag-fill', 'tag-edge', 'tag-corner', 'tag-padding', 'tag-size', 'check-edge', 'check-corner',
  // Where the parts of the menus are
  ...Object.keys(partPlaces).map(part => `place-${part}`), 'bar-width', 'bar-gap', 'bar-corner',
].map(name => `--athens-${name}`);

/** What older themes set. Athens reads it and does nothing with it. */
const retired = ['--athens-place-account'];

/** Of a file with its typefaces and pictures in it. */
export const maxThemeSize = 1_000_000;

export interface Theme {
  name: string;
  /** The properties of `:root`, by name. */
  light: Record<string, string>;
  /** The properties of `.dark`. They go on top of `light`. */
  dark: Record<string, string>;
  /** The rules of its typefaces, as CSS. */
  fonts: string[];
}

const known = new Set(themeProperties);

const functions = new Set([
  'var', 'calc', 'min', 'max', 'clamp', 'rgb', 'rgba', 'hsl', 'hsla', 'hwb', 'lab', 'lch', 'oklab', 'oklch',
  'color', 'color-mix', 'linear-gradient', 'radial-gradient', 'conic-gradient',
  'repeating-linear-gradient', 'repeating-radial-gradient', 'repeating-conic-gradient',
]);

const dataUrl = /url\(\s*(?:"data:[^"]*"|'data:[^']*'|data:[^\s"'()]*)\s*\)/gi;

/** Throws when `value` could load something, or uses CSS that themes may not. */
const check = (property: string, value: string) => {
  // An escape can spell `url` in a way that the next lines do not see.
  if (value.includes('\\')) throw new Error(`${property} has a backslash, which a theme cannot use.`);
  const rest = value.replace(dataUrl, ' ');
  if (/url\(/i.test(rest)) {
    throw new Error(`${property} loads something from outside. Put it in the file, as url("data:...").`);
  }
  for (const [, name] of rest.replace(/"[^"]*"|'[^']*'/g, '""').matchAll(/([\w-]+)\(/g)) {
    if (!functions.has(name.toLowerCase())) throw new Error(`${property} uses ${name}(), which a theme cannot use.`);
  }
};

const checkPlace = (property: string, value: string, isDark: boolean) => {
  const places = partPlaces[property.replace('--athens-place-', '') as Part];
  if (!property.startsWith('--athens-place-') || !places) return;
  if (isDark) throw new Error(`${property} belongs in :root. A part has the same place in both modes.`);
  if (!places.includes(value)) throw new Error(`${property} can be ${places.join(', ')}, and not ${value}.`);
};

const unquote = (value: string) => value.trim().replace(/^(["'])(.*)\1$/, '$2').trim();

/** Reads a theme file. Throws an error with words for the person when it is not one. */
export const readTheme = (css: string, fileName = 'theme.css'): Theme => {
  if (css.length > maxThemeSize) throw new Error('The file is larger than 1 MB.');
  const sheet = new CSSStyleSheet();
  // `replaceSync` leaves out @import without a word.
  if (/@import/i.test(css)) throw new Error('A theme cannot use @import. Put everything in the one file.');
  sheet.replaceSync(css);

  const theme: Theme = { name: '', light: {}, dark: {}, fonts: [] };
  for (const rule of Array.from(sheet.cssRules)) {
    if (rule instanceof CSSFontFaceRule) {
      check('@font-face', rule.cssText);
      theme.fonts.push(rule.cssText);
      continue;
    }
    if (!(rule instanceof CSSStyleRule)) {
      throw new Error(`A theme cannot use ${rule.cssText.split(/[\s{]/)[0]}.`);
    }
    const place = { ':root': theme.light, '.dark': theme.dark }[rule.selectorText];
    if (!place) throw new Error(`A theme sets properties in :root and .dark only, not in ${rule.selectorText}.`);
    if (rule.cssRules?.length) throw new Error('A theme cannot have a rule inside another.');
    for (const property of Array.from(rule.style)) {
      if (retired.includes(property)) continue;
      if (!known.has(property)) throw new Error(`Athens does not know the property ${property}.`);
      if (rule.style.getPropertyPriority(property)) throw new Error(`${property} has !important, which a theme cannot use.`);
      const value = rule.style.getPropertyValue(property).trim();
      check(property, value);
      checkPlace(property, value, place === theme.dark);
      place[property] = value;
    }
  }
  if (Object.keys(theme.light).length === 0) throw new Error('The file sets no property of a theme in :root.');
  theme.name = unquote(theme.light['--athens-name'] ?? '') || fileName.replace(/\.css$/i, '');
  return theme;
};

const block = (selector: string, properties: Record<string, string>) =>
  `${selector} {\n${Object.entries(properties).map(([name, value]) => `  ${name}: ${value};\n`).join('')}}\n`;

/** The CSS that shows `themes`, each on top of the ones before it. */
export const themeCss = (themes: Theme[]) =>
  themes.map(({ fonts, light, dark }) => [...fonts, block(':root', light), block('.dark', dark)].join('\n')).join('\n');

/** The properties of `themes` in one mode, as inline style. The later theme wins. */
export const themeStyle = (themes: Theme[], isDark: boolean): Record<string, string> =>
  Object.assign({}, ...themes.flatMap(({ light, dark }) => (isDark ? [light, dark] : [light])));

/** The color of the open graph, which a theme can use, until the graph says another. */
const graphColor = ':root { --graph-color: #0062be; }\n';

/** Shows `themes` in the whole document. */
export const showThemes = (themes: Theme[]) => {
  let style = document.getElementById('athens-theme');
  if (!style) {
    style = document.createElement('style');
    style.id = 'athens-theme';
    document.head.append(style);
  }
  style.textContent = graphColor + themeCss(themes);
};

/** Where each part is on a wide screen when `themes` show. The later theme wins. */
export const themeLayout = (themes: Theme[]): Record<Part, Place> => {
  const style = themeStyle(themes, false);
  const parts = Object.keys(partPlaces) as Part[];
  const layout = Object.fromEntries(parts.map(part => [part, style[`--athens-place-${part}`]])) as Record<Part, Place>;
  // The name of the graph alone makes no left menu. That goes over the menu, so it is at the left with it.
  const hasLeftMenu = parts.some(part => part !== 'graph' && layout[part] === 'left');
  // The menu cannot be in itself, and what is new has a button of its own.
  const besideOthers = hasLeftMenu ? 'left' : parts.some(part => layout[part] === 'bottom') ? 'bottom' : 'top';
  for (const part of ['graph', 'notifications'] as const) {
    if (layout[part] === 'menu') layout[part] = besideOthers;
  }
  if (hasLeftMenu) layout.graph = 'left';
  for (const part of parts) {
    if (hasLeftMenu && layout[part] === 'menu') layout[part] = 'left';
    if (!hasLeftMenu && layout[part] === 'left') layout[part] = 'top';
  }
  return layout;
};
