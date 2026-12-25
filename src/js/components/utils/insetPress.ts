// For a button that fills its share of a bar: the pressed background and the
// focus ring are painted `inset` from its edges, and the button keeps its size.

export const insetPress = (inset: string) => ({
  WebkitTapHighlightColor: 'transparent',
  '&::before': { content: '""', position: 'absolute', inset, borderRadius: 'md', zIndex: -1 },
  '&:active:not([aria-disabled])::before': { bg: 'interaction.surface.active' },
  '&:focus-visible::before': { boxShadow: 'focusInset' },
});
