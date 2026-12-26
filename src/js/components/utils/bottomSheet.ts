// Styles that make something small a sheet on the bottom edge below `md`, above the
// on-screen keyboard. From `md` up it is as the recipe has it.

// Style props of a dialog.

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

// The `css` of a popover. Its library places it next to its button in an inline
// style, hence `!important`.
export const sheetPopoverPositioner = {
  mdDown: {
    position: 'fixed !important',
    top: 'auto !important',
    bottom: 'var(--keyboard-inset) !important',
    left: '0 !important',
    right: '0 !important',
    transform: 'none !important',
  },
};

export const sheetPopoverContent = {
  mdDown: { width: '100%', pb: 'var(--safe-area-inset-bottom)' },
};
