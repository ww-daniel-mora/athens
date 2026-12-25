// Style props that make a small dialog a sheet on the bottom edge below `md`,
// above the on-screen keyboard. From `md` up they give the recipe's own values.

export const sheetPositioner = {
  alignItems: { base: 'flex-end', md: 'flex-start' },
  height: { base: 'var(--screen-height)', md: '100dvh' },
};

export const sheetContent = {
  my: { base: 0, md: 16 },
  maxWidth: { base: '100%', md: 'md' },
  borderBottomRadius: { base: 0, md: 'l3' },
  maxHeight: { base: '100%', md: 'none' },
  overflowY: { base: 'auto', md: 'visible' },
  pb: { base: 'var(--safe-area-inset-bottom)', md: 0 },
} as const;
