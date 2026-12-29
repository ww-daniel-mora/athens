// The names that components use, and the property of a theme (themeFile.ts) that each takes.
// A mode or a theme changes the properties, so no token has a value for the dark mode.
//
// Lives here (under src/js/components) rather than beside theme.js, because src/js/components
// is the only tree that Babel's `yarn components` compiles. theme.js is resolved by shadow-cljs
// and can reach in here.
const v = (name: string) => ({ default: `var(--athens-${name})` });
const mix = (name: string, share: string) =>
  ({ default: `color-mix(in srgb, var(--athens-${name}) ${share}, transparent)` });

export const semanticTokensV2Shape = {
  shadows: {
    focus: { default: '0 0 0 3px var(--athens-focus)' },
    focusInset: { default: 'inset 0 0 0 3px var(--athens-focus)' },
    focusPlaceholder: { default: '0 0 0 3px transparent' },
    focusPlaceholderInset: { default: 'inset 0 0 0 3px transparent' },
    page: v('popup-shadow'),
    menu: v('popup-shadow'),
    popover: v('popup-shadow'),
    tooltip: v('popup-shadow'),
    dialog: v('dialog-shadow'),
  },
  colors: {
    // What stands out without being a button: the same hue as a link.
    brand: v('link'),
    accent: v('accent'),
    accentContrast: v('accent-text'),
    "separator.border": v('border'),
    "separator.divider": v('divider'),
    // From the page, "floor", up: what lies on it is a card, what lies on that is raised.
    "background.floor": v('page'),
    "background.menu": v('menu'),
    "background.basement": v('sunken'),
    "background.upper": v('card'),
    "background.attic": v('raised'),
    "background.vibrancy": v('popup'),
    "foreground.primary": v('text'),
    "foreground.secondary": v('text-quiet'),
    "foreground.tertiary": v('text-faint'),
    "interaction.surface": v('fill'),
    "interaction.surface.hover": v('hover'),
    "interaction.surface.active": v('press'),
    // A filled sign or link has letters in the color of the page.
    error: v('error'),
    info: v('info'),
    infoText: v('page'),
    warning: v('warning'),
    success: v('success'),
    notification: v('alert'),
    notificationText: v('page'),
    textHighlight: v('highlight'),
    highlight: v('badge'),
    highlightContrast: v('badge-text'),
    link: v('link'),
    linkContrast: v('page'),
    gold: v('highlight'),
    goldContrast: v('highlight-text'),
    badge: v('badge'),
    badgeContrast: v('badge-text'),
    // The tiles of graphs: white letters read on each (>= 4.5:1), in every theme.
    "graph.blue": { default: '#0062BE' },
    "graph.purple": { default: '#611A58' },
    "graph.green": { default: '#1F7A4D' },
    "graph.red": { default: '#B8463A' },
    "graph.teal": { default: '#00798F' },
    "graph.brown": { default: '#8A5A00' },
    graphContrast: { default: '#fff' },
    "ref.foreground": mix('highlight', '55%'),
    "ref.background": mix('highlight', '20%'),
  }
}
