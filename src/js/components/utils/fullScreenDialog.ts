// Style props for the content of a dialog that fills the screen. It ends at the
// on-screen keyboard, and its padding keeps clear of cutouts and the gesture bar.
// What does not fit scrolls inside it.

export const fullScreen = {
  maxWidth: '100dvw',
  minHeight: 'var(--screen-height)',
  maxHeight: 'var(--screen-height)',
  my: 0,
  borderRadius: 0,
  pt: 'var(--safe-area-inset-top)',
  pr: 'var(--safe-area-inset-right)',
  pb: 'var(--safe-area-inset-bottom)',
  pl: 'var(--safe-area-inset-left)',
} as const;

/** `fullScreen` for a dialog that fills the screen only below `md`. */
export const fullScreenBelowMd = Object.fromEntries(
  Object.entries(fullScreen).map(([name, value]) => [name, { mdDown: value }]));
