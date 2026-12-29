// Raw {default, _dark}-shaped semantic token data - the single source of truth shared by:
//   - src/js/theme/theme.js (CLJS-facing, wraps this into v3's {value: {_light, _dark}} shape
//     via toSemanticTokenGroup for the actual Chakra system)
//   - any TSX component under src/js/components that needs the literal value outside Chakra's
//     token/style-prop system entirely (e.g. EmojiPicker.tsx setting CSS custom properties by
//     hand for the <emoji-picker> web component, which doesn't participate in Chakra's styling)
//
// Lives here (under src/js/components) rather than in src/js/theme, despite theme.js being its
// "primary" consumer, because src/js/components is the only tree Babel's `yarn components` step
// compiles - a TSX file outside it can't reach src/js/theme via a relative import (the output
// tree only mirrors src/js/components/**, so such an import would resolve against the wrong
// directory once compiled). theme.js itself isn't Babel-processed (shadow-cljs resolves it
// directly), so it can still reach into this directory via a relative import with no such issue.
export const semanticTokensV2Shape = {
  shadows: {
    focus: {
      default: "focusLight",
      _dark: "focusDark",
    },
    focusInset: {
      default: "focusInsetLight",
      _dark: "focusInsetDark",
    },
    focusPlaceholder: {
      default: '0 0 0 3px transparent'
    },
    focusPlaceholderInset: {
      default: 'inset 0 0 0 3px transparent'
    },
    page: {
      default: "0 0.25rem 1rem #00000022",
      _dark: "0 0.25rem 1rem #00000055",
    },
    menu: {
      default: "0 0.25rem 1rem #00000022",
      _dark: "0 0.25rem 1rem #00000088",
    },
    popover: {
      default: "0 0.25rem 1rem #00000055",
      _dark: "0 0.25rem 1rem #00000088",
    },
    tooltip: {
      default: "0 0.125rem 0.5rem #00000055",
    },
    dialog: {
      default: "0 0.25rem 1rem #00000022",
    },
  },
  colors: {
    brand: {
      default: '#0071DB',
      _dark: '#498eda'
    },
    // separator colors
    "separator.border": {
      default: '#00000033',
      _dark: '#ffffff22'
    },
    "separator.divider": {
      default: '#00000022',
      _dark: '#ffffff11'
    },
    // background colors
    "background.floor": {
      default: '#F6F6F6',
      _dark: '#1A1A1A'
    },
    "background.basement": {
      default: '#fff',
      _dark: '#141414'
    },
    "background.upper": {
      default: '#fbfbfb',
      _dark: '#222'
    },
    "background.attic": {
      default: '#fff',
      _dark: '#333'
    },
    "background.vibrancy": {
      default: '#ffffffaa',
      _dark: '#222222aa'
    },
    // foreground colors
    "foreground.primary": {
      default: 'hsla(0, 0%, 0%, 0.87)',
      _dark: 'hsla(0, 0%, 100%, 0.83)'
    },
    "foreground.secondary": {
      default: 'hsla(0, 0%, 0%, 0.57)',
      _dark: 'hsla(0, 0%, 100%, 0.5)'
    },
    "foreground.tertiary": {
      default: 'hsla(0, 0%, 0%, 0.2)',
      _dark: 'hsla(0, 0%, 100%, 0.2)'
    },
    // interactions
    "interaction.surface": {
      default: 'hsla(0, 0%, 0%, 0.04)',
      _dark: 'hsla(0, 0%, 100%, 0.04)',
    },
    "interaction.surface.hover": {
      default: 'hsla(0, 0%, 0%, 0.08)',
      _dark: 'hsla(0, 0%, 100%, 0.08)',
    },
    "interaction.surface.active": {
      default: 'hsla(0, 0%, 0%, 0.12)',
      _dark: 'hsla(0, 0%, 100%, 0.16)',
    },
    // status colors
    error: {
      default: '#D20000',
      _dark: '#DE3C21'
    },
    info: {
      default: '#0071DB',
      _dark: '#498eda'
    },
    infoText: {
      default: '#fff',
      _dark: '#fff'
    },
    // Distinct hues that read as text (>= 4.5:1) on every background step
    // in both themes: warning was a copy of error, and success's dark value
    // was the brand blue.
    warning: {
      default: '#9A5B00',
      _dark: '#F5B73D'
    },
    success: {
      default: '#1A7F37',
      _dark: '#4CBB17'
    },

    // Notifications
    notification: {
      default: '#d70015',
      _dark: '#ff6961'
    },
    notificationText: {
      default: '#fff',
      _dark: '#fff'
    },

    // other colors
    textHighlight: {
      default: '#ffdb8a',
      _dark: '#FBBE63'
    },
    "highlight": {
      default: '#F9A132',
      _dark: '#FBBE63'
    },
    highlightContrast: {
      default: '#000',
      _dark: '#000'
    },
    // Slightly deeper than `brand` in light mode: #0071DB is 4.43:1 on
    // background.floor, just under the 4.5:1 text threshold.
    link: {
      default: '#006CD1',
      _dark: '#498eda'
    },
    linkContrast: {
      default: '#fff',
      _dark: '#fff'
    },

    gold: {
      default: '#F9A132',
      _dark: '#FBBE63'
    },
    goldContrast: {
      default: '#000',
      _dark: '#000'
    },

    // The tiles of graphs: white letters read on each (>= 4.5:1), in both themes.
    "graph.blue": { default: '#0062BE' },
    "graph.purple": { default: '#611A58' },
    "graph.green": { default: '#1F7A4D' },
    "graph.red": { default: '#B8463A' },
    "graph.teal": { default: '#00798F' },
    "graph.brown": { default: '#8A5A00' },
    graphContrast: { default: '#fff' },

    // block content colors
    "ref.foreground": {
      default: "#fbbe63bb",
      _dark: "#fbbe6366",
    },
    "ref.background": {
      default: "#fbbe6344",
      _dark: "#fbbe6311",
    }
  }
}

export const rawSemanticColors = Object.fromEntries(
  Object.entries(semanticTokensV2Shape.colors).map(([k, v]) => [k, v])
)
export const rawSemanticShadows = Object.fromEntries(
  Object.entries(semanticTokensV2Shape.shadows).map(([k, v]) => [k, v])
)
