/**
 * What `value` is as a color now, such as `var(--athens-link)`. For what cannot use a
 * variable, such as a canvas. Undefined when the browser gives no canvas.
 */
export const colorNow = (value: string) => {
  const probe = document.createElement('i');
  probe.style.cssText = `position: absolute; visibility: hidden; color: ${value}`;
  document.body.append(probe);
  const { color } = getComputedStyle(probe);
  probe.remove();
  // The canvas turns every way to write a color, such as color-mix(), into plain numbers.
  const context = document.createElement('canvas').getContext('2d', { willReadFrequently: true });
  if (!context) return undefined;
  context.fillStyle = color;
  context.fillRect(0, 0, 1, 1);
  const [r, g, b, alpha] = context.getImageData(0, 0, 1, 1).data;
  return alpha === 255 ? `rgb(${r}, ${g}, ${b})` : `rgba(${r}, ${g}, ${b}, ${(alpha / 255).toFixed(3)})`;
};

/**
 * Gives the browser's own bars the color of the menus, and its scrollbars and lists the
 * lightness of the page. Both follow the theme and the mode that are chosen in the app, not
 * those of the system, so a `prefers-color-scheme` query would be wrong.
 *
 * Keeps the colors on the device too, for the page that service-worker.js shows while the
 * server is away.
 */
export const setThemeColor = () => {
  const [r, g, b] = (colorNow('var(--athens-page)') ?? '').match(/\d+/g)?.map(Number) ?? [];
  const scheme = 0.299 * r + 0.587 * g + 0.114 * b < 128 ? 'dark' : 'light';
  document.documentElement.style.colorScheme = scheme;
  const color = colorNow('var(--athens-menu)');
  if (!color) return;
  document.querySelector('meta[name="theme-color"]')?.setAttribute('content', color);
  try {
    localStorage.setItem('athens/colors', JSON.stringify({
      'color-scheme': scheme,
      '--floor': color,
      '--text': colorNow('var(--athens-menu-text)'),
      '--button': colorNow('var(--athens-accent)'),
      '--on-button': colorNow('var(--athens-accent-text)'),
    }));
  } catch {
    // The browser keeps nothing. That page then has the colors of Nameplate.
  }
};
