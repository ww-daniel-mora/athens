// Style props that make a small dialog a sheet on the bottom edge below `md`,
// above the on-screen keyboard. From `md` up the dialog is as the recipe has it.

export const sheetPositioner = {
  alignItems: { mdDown: 'flex-end' },
  height: { mdDown: 'var(--screen-height)' },
};

export const sheetContent = {
  my: { mdDown: 0 },
  maxWidth: { mdDown: '100%' },
  borderBottomRadius: { mdDown: 0 },
  maxHeight: { mdDown: '100%' },
  overflowY: { mdDown: 'auto' },
  pb: { mdDown: 'var(--safe-area-inset-bottom)' },
} as const;
