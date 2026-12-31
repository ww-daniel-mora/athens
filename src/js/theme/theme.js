import { createSystem, defaultConfig, defineConfig, defineRecipe, defineSlotRecipe } from '@chakra-ui/react'
import { spacing } from './spacing'
import { semanticTokensV2Shape } from '../components/theme/rawSemanticTokens'

// Overrides of Chakra's own theme.

const buttonIconFontSize = {
  xs: "16px",
  sm: "20px",
  md: "24px",
  lg: "32px",
}

// What a theme can change is a custom property of its own (components/theme/themeFile.ts).
const fonts = {
  body: 'var(--athens-font)',
  default: 'var(--athens-font)',
  heading: 'var(--athens-font-title)',
  code: 'var(--athens-font-code)',
}

const radii = {
  none: '0',
  sm: 'var(--athens-corner-small)',
  md: 'var(--athens-corner)',
  lg: 'var(--athens-corner-large)',
  full: '9999px',
}

// Controls are at least 44x44 under a finger.
// min-* so that no glyph grows and a size set on the control still applies to a
// fine pointer. A component that sets its own minWidth/minHeight overrides the
// recipe and has to repeat this, with --touch-target.
const touchTarget = {
  '@media (pointer: coarse)': {
    minWidth: 'var(--touch-target)',
    minHeight: 'var(--touch-target)',
  },
}

// The picture and the edge that a theme can give to a button.
const buttonFace = {
  backgroundImage: 'var(--athens-button-image)',
  boxShadow: 'var(--athens-button-shadow)',
}

const layerStyles = {
  // Quiet until the pointer is over the `.reveal-scope` around it, or focus is
  // in it. A finger cannot hover, so under one it always shows. Without that it
  // would be invisible and still take taps.
  revealOnHover: {
    value: {
      opacity: 0,
      '.reveal-scope:hover &, &:focus-visible, &:focus-within': { opacity: 1 },
      '@media (pointer: coarse)': { opacity: 1 },
    },
  },
  // For a control that has no recipe (links used as controls): the box grows
  // and its content stays in the middle of it.
  touchTarget: {
    value: {
      '@media (pointer: coarse)': {
        ...touchTarget['@media (pointer: coarse)'],
        display: 'inline-flex',
        alignItems: 'center',
      },
    },
  },
  // A row of a menu. The one of what is open can reach the page, with a curve above and below.
  menuRow: {
    value: {
      position: 'relative',
      fontSize: 'var(--athens-menu-size)',
      '&[data-active], &[data-active]:hover': {
        color: 'var(--athens-current-text)',
        background: 'var(--athens-current)',
        borderRadius: 'var(--athens-current-corner)',
        marginInlineEnd: 'calc(var(--athens-current-end) - var(--menu-gutter))',
        overflow: 'visible',
      },
      '&[data-active]:not(:focus-visible)': {
        boxShadow: 'var(--athens-current-shadow)',
      },
      '&[data-active]::before, &[data-active]::after': {
        content: '""',
        position: 'absolute',
        insetInlineEnd: 0,
        width: 'var(--athens-current-curve)',
        height: 'var(--athens-current-curve)',
        background: 'radial-gradient(circle at 0 0, transparent calc(var(--athens-current-curve) - 0.4px), var(--athens-current) var(--athens-current-curve))',
        pointerEvents: 'none',
      },
      '&[data-active]::before': {
        bottom: '100%',
      },
      '&[data-active]::after': {
        top: '100%',
        transform: 'scaleY(-1)',
      },
    },
  },
  card: {
    value: {
      bg: 'background.upper',
      borderRadius: 'md',
    },
  },
  cardDark: {
    value: {
      bg: 'background.attic',
      borderRadius: 'md',
    },
  },
}

const toSemanticTokenGroup = (group) =>
  Object.fromEntries(Object.entries(group).map(([key, { default: value }]) => [key, { value }]))

// Chakra's own names for colors. Its components use them wherever no recipe below says
// otherwise, and its values would not follow a theme.
const chakraColors = {
  bg: {
    DEFAULT: 'page', subtle: 'card', muted: 'fill', emphasized: 'hover', panel: 'popup',
  },
  fg: {
    DEFAULT: 'text', muted: 'text-quiet', subtle: 'text-quiet',
    error: 'error', warning: 'warning', success: 'success', info: 'info',
  },
  border: {
    DEFAULT: 'divider', muted: 'divider', subtle: 'divider', emphasized: 'border',
    error: 'error', warning: 'warning', success: 'success', info: 'info',
  },
  gray: {
    contrast: 'page', fg: 'text', subtle: 'fill', muted: 'hover', emphasized: 'press',
    solid: 'text', focusRing: 'focus', border: 'divider',
  },
}

const semanticTokens = {
  shadows: toSemanticTokenGroup(semanticTokensV2Shape.shadows),
  colors: {
    ...Object.fromEntries(Object.entries(chakraColors).map(([group, names]) => [
      group,
      Object.fromEntries(Object.entries(names).map(([key, name]) => [key, { value: `var(--athens-${name})` }])),
    ])),
    ...toSemanticTokenGroup(semanticTokensV2Shape.colors),
  },
}

const sizes = {
  ...spacing
}

// Recursively wraps every leaf CSS value in a token group as {value: X} - needed because
// `sizes` here is nested ({space: {0.25: '0.125rem', ...}}), not flat.
const toTokenGroup = (group) =>
  Object.fromEntries(
    Object.entries(group).map(([k, v]) => [
      k,
      typeof v === 'object' && v !== null ? toTokenGroup(v) : { value: v },
    ])
  )

// v2's component recipes, ported to v3's static defineRecipe/defineSlotRecipe shape (see the
// header comment above). createSystem deep-merges these into Chakra's own default recipes by
// key (verified directly - a custom `recipes.button.base` only adds/overrides the keys it sets,
// it doesn't replace the default recipe wholesale), so only the deltas from Chakra's defaults
// need to be listed here, same as v2's baseStyle/variants overrides did against Chakra v2's
// defaults. Two things v2 could do that v3's static recipes can't: theme-aware style *functions*
// (e.g. old Button's per-colorMode branch, old Avatar/Spinner's prop-driven baseStyle) and modal
// dark-mode branching via `theme.semanticTokens` at render time - both are handled below by
// leaning on the semantic tokens' own automatic light/dark CSS-condition resolution instead, or
// (for Avatar's makeAvatarColor contrast fn) moved directly into SimpleAvatar.tsx. Page and Empty
// are already fully ported as static style objects directly in their own TSX files, not through
// the recipe system - no entry needed here.

const recipes = {
  input: defineRecipe({ base: touchTarget }),
  button: defineRecipe({
    base: {
      ...touchTarget,
      transitionTimingFunction: 'ease-out',
      color: 'inherit',
      _active: {
        transitionDuration: '0s',
      },
      _focus: {
        outline: 'none',
        boxShadow: 'none',
      },
      _focusVisible: {
        outline: 'none',
        boxShadow: 'focus',
      },
    },
    variants: {
      variant: {
        link: {
          color: 'link',
          borderRadius: '1px',
          _active: {
            color: 'link',
            opacity: 0.8,
          },
        },
        solid: {
          ...buttonFace,
          bg: 'interaction.surface',
          color: 'inherit',
          _hover: {
            bg: 'interaction.surface.hover',
          },
          _expanded: {
            bg: 'interaction.surface.hover',
          },
          _active: {
            color: 'foreground.primary',
            bg: 'interaction.surface.active',
          },
        },
        ghost: {
          bg: 'transparent',
          color: 'foreground.primary',
          _hover: {
            bg: 'interaction.surface.hover',
          },
          _active: {
            color: 'foreground.primary',
            bg: 'interaction.surface.active',
          },
        },
        outline: {
          ...buttonFace,
          bg: 'transparent',
          // Chakra's own outline text color resolves to a near-black in dark
          // mode (1.06:1 on background.upper); take it from the semantic tokens.
          color: 'foreground.primary',
          borderWidth: '1px',
          borderStyle: 'solid',
          borderColor: 'interaction.surface.hover',
          _hover: {
            borderColor: 'transparent',
            bg: 'interaction.surface.hover',
          },
          _active: {
            color: 'foreground.primary',
            bg: 'interaction.surface.active',
            borderColor: 'transparent',
          },
        },
      },
      // colorPalette isn't a variant axis by default - declaring it (even with an empty style)
      // is what makes it matchable from compoundVariants below.
      colorPalette: {
        subtle: {},
      },
    },
    // v2's ghost variant read colorScheme==='subtle' at render time to switch text color; v3's
    // recipes are static, so the same effect needs a compoundVariant instead of a dynamic fn.
    compoundVariants: [
      // A link is text. It starts where the text around it starts, so none of
      // the box of a button's size is left. A compound variant wins over `size`.
      {
        variant: 'link',
        css: {
          height: 'auto',
          minWidth: 0,
          paddingInline: 0,
          borderWidth: 0,
          justifyContent: 'flex-start',
        },
      },
      {
        variant: 'ghost',
        colorPalette: 'subtle',
        css: {
          color: 'foreground.secondary',
          // The pressed/active fill is darker than the idle one, so the
          // secondary text color drops under 4:1 on it (3.97:1 in dark).
          _active: {
            color: 'foreground.primary',
          },
        },
      },
    ],
  }),
  // Chakra's Link sets its own colorPalette color, which hides the color an
  // ancestor (e.g. the sidebar footer) chose and is near-black in dark mode.
  // Links that want the link color say so (parse_renderer sets its own).
  link: defineRecipe({
    variants: {
      variant: {
        plain: { color: 'inherit' },
        underline: { color: 'inherit' },
      },
    },
  }),
  separator: defineRecipe({
    base: {
      borderColor: 'separator.divider',
    },
  }),
  spinner: defineRecipe({
    base: {
      color: 'separator.border',
    },
  }),
}

// Style only the parts that differ. A `slots` list here would replace Chakra's
// own by position, and the parts pushed out would lose all their styles.
const slotRecipes = {
  nativeSelect: defineSlotRecipe({
    base: { field: touchTarget },
  }),
  combobox: defineSlotRecipe({
    base: { input: touchTarget, item: touchTarget },
  }),
  field: defineSlotRecipe({
    base: {
      label: {
        fontSize: 'sm',
        color: 'foreground.secondary',
      },
    },
  }),
  accordion: defineSlotRecipe({
    base: {
      itemTrigger: {
        borderRadius: 'sm',
        borderColor: 'separator.border',
        _hover: {
          bg: 'interaction.surface.hover',
        },
        _active: {
          bg: 'interaction.surface.active',
        },
        _focus: {
          outline: 'none',
          boxShadow: 'none',
        },
        _focusVisible: {
          outline: 'none',
          boxShadow: 'focusInset',
        },
      },
    },
  }),
  breadcrumb: defineSlotRecipe({
    base: {
      list: {
        lineHeight: 1.5,
      },
      separator: {
        color: 'separator.border',
      },
      item: {
        overflow: 'hidden',
        '.fmt': {
          display: 'none',
        },
      },
    },
    variants: {
      variant: {
        strict: {
          link: {
            overflow: 'hidden !important',
            textOverflow: 'ellipsis !important',
            // Applies to everything except descendants of TODO checkboxes.
            "*:not([data-checked] *):not([data-unchecked] *):not([class*='checkbox'])": {
              fontSize: 'inherit !important',
              fontWeight: 'inherit !important',
              lineHeight: 'inherit !important',
              fontFamily: 'inherit !important',
              color: 'inherit !important',
              background: 'none !important',
              textDecoration: 'none !important',
              display: 'inline !important',
            },
          },
        },
      },
    },
  }),
  menu: defineSlotRecipe({
    base: {
      // No zIndex: Chakra puts a menu over whatever holds its button, such as a sheet.
      content: {
        overflow: 'hidden',
        p: 0,
        bg: 'background.vibrancy',
        borderColor: 'separator.border',
        backdropFilter: 'blur(20px)',
        minWidth: '0',
        width: 'max-content',
        shadow: 'menu',
      },
      itemGroupLabel: {
        color: 'foreground.secondary',
        fontSize: '0.75em',
        fontWeight: '700',
      },
      itemCommand: {
        color: 'foreground.secondary',
        opacity: 1,
      },
      item: {
        ...touchTarget,
        '&[data-highlighted]': {
          background: 'interaction.surface.hover',
        },
        // set on an item that's itself a submenu trigger, while its submenu is open.
        '&[data-state=open]': {
          background: 'interaction.surface.active',
        },
        '& svg': {
          flexShrink: 0,
          fontSize: '1.5em',
          // Chakra v3's Icon `size: inherit` recipe supplies no dimensions
          // (v2 implicitly used 1em), so a bare createIcon SVG otherwise
          // expands to the menu item's available width.
          width: '1em',
          height: '1em',
        },
      },
    },
    variants: {
      size: {
        sm: {
          content: {
            borderRadius: 'md',
            padding: '1.5',
          },
          item: {
            gap: '3',
            px: '3',
            py: '1.5',
            minHeight: '9',
            borderRadius: 'sm',
            fontWeight: 'medium',
          },
          separator: {
            my: '1.5',
            mx: '0',
          },
        },
      },
    },
    defaultVariants: {
      size: 'sm',
    },
  }),
  // No exit animation on any dialog. Closing one often renders a page in the
  // same tick; if that blocks the main thread for longer than the fade, its
  // animationend fires before Zag's presence machine listens, and an invisible
  // backdrop stays up swallowing every click. With no animation name Zag
  // unmounts it at once.
  dialog: defineSlotRecipe({
    base: {
      backdrop: {
        _closed: {
          animationName: 'none',
        },
      },
      positioner: {
        _focus: {
          outline: 'none',
        },
      },
      content: {
        shadow: 'dialog',
        border: '1px solid',
        borderColor: 'separator.divider',
        bg: 'background.upper',
      },
    },
    // The default motion preset names the content's exit animation, and a
    // variant outranks the base above.
    variants: {
      motionPreset: {
        scale: {
          content: {
            _closed: {
              animationName: 'none',
            },
          },
        },
      },
    },
  }),
  popover: defineSlotRecipe({
    base: {
      content: {
        bg: 'background.upper',
        shadow: 'popover',
        _focus: {
          outline: 'none',
          shadow: 'popover',
        },
        _focusVisible: {
          shadow: 'popover',
        },
      },
    },
    variants: {
      size: {
        sm: {
          content: {
            borderRadius: 'sm',
            width: '10rem',
          },
        },
        md: {
          content: {
            borderRadius: 'md',
            width: '20rem',
          },
        },
        lg: {
          content: {
            borderRadius: 'md',
            width: '30rem',
          },
        },
      },
    },
  }),
  // This originally only declared the `control` slot (to recolor the toggle from v2's
  // default blue to Athens's own tokens) and no `base`/`size` at all - which doesn't just
  // skip color inheritance, it means `root` (and `label`/`thumb`) have NO recipe entry
  // whatsoever: no generated class, no layout. Confirmed directly on a live page: the
  // switch root <label> had zero classes and computed to display:inline, gap:normal,
  // align-items:normal - a plain unstyled inline element, which is exactly why switches
  // rendered with no gap and misaligned against their label text. Restored the missing
  // slots/base/size scaffolding here (mirrors @chakra-ui/react's own default switch
  // recipe structure - see node_modules/@chakra-ui/react/dist/cjs/theme/recipes/
  // switch.cjs), keeping only Athens's own color choice as the actual delta.
  switch: defineSlotRecipe({
    base: {
      root: {
        ...touchTarget,
        display: 'inline-flex',
        gap: '2.5',
        alignItems: 'center',
        position: 'relative',
        verticalAlign: 'middle',
        '--switch-diff': 'calc(var(--switch-width) - var(--switch-height))',
        '--switch-x': 'var(--switch-diff)',
      },
      control: {
        display: 'inline-flex',
        flexShrink: 0,
        borderRadius: 'full',
        position: 'relative',
        width: 'var(--switch-width)',
        height: 'var(--switch-height)',
        transition: 'backgrounds',
      },
      thumb: {
        borderRadius: 'inherit',
        transitionProperty: 'translate',
        transitionDuration: 'fast',
        _checked: {
          translate: 'var(--switch-x) 0',
        },
      },
    },
    variants: {
      variant: {
        solid: {
          control: {
            bg: 'foreground.tertiary',
            _checked: {
              bg: 'link',
            },
          },
          thumb: {
            bg: 'white',
            width: 'var(--switch-height)',
            height: 'var(--switch-height)',
          },
        },
      },
      size: {
        md: {
          root: {
            '--switch-width': 'sizes.10',
            '--switch-height': 'sizes.5',
          },
        },
      },
    },
    defaultVariants: {
      variant: 'solid',
      size: 'md',
    },
  }),
  table: defineSlotRecipe({
    base: {
      cell: {
        borderColor: 'separator.divider',
      },
      columnHeader: {
        borderColor: 'separator.divider',
      },
    },
    variants: {
      striped: {
        true: {
          cell: {
            border: 'none',
          },
          columnHeader: {
            border: 'none',
          },
          row: {
            // nth-of-type covers plain (non-virtualized) tables; the .index-odd/-even classes
            // (set by AllPagesTable.tsx/Query/Table.tsx's Row renderer) cover react-window's
            // virtualized rows, where every row is a fresh sibling-1-of-1 and nth-of-type can't
            // tell odd from even on its own.
            '&:nth-of-type(odd):not(.index-even) td, &.index-odd td, &:nth-of-type(odd):not(.index-even) [role=cell], &.index-odd [role=cell]': {
              background: 'background.upper',
            },
            '&:nth-of-type(odd):not(.index-even) td:first-of-type, &.index-odd td:first-of-type, &:nth-of-type(odd):not(.index-even) [role=cell]:first-of-type, &.index-odd [role=cell]:first-of-type': {
              borderLeftRadius: 'lg',
            },
            '&:nth-of-type(odd):not(.index-even) td:last-of-type, &.index-odd td:last-of-type, &:nth-of-type(odd):not(.index-even) [role=cell]:last-of-type, &.index-odd [role=cell]:last-of-type': {
              borderRightRadius: 'lg',
            },
          },
        },
      },
    },
  }),
  tooltip: defineSlotRecipe({
    base: {
      content: {
        bg: 'background.attic',
        color: 'foreground.primary',
        shadow: 'tooltip',
        px: '8px',
        py: '2px',
        borderRadius: 'sm',
        fontWeight: 'medium',
        fontSize: 'sm',
        boxShadow: 'md',
        maxW: '320px',
        zIndex: 'tooltip',
      },
    },
  }),
  alert: defineSlotRecipe({
    variants: {
      variant: {
        subtle: {
          root: {
            borderRadius: 'md',
          },
          title: {
            fontWeight: 'normal',
          },
        },
      },
    },
  }),
  // v3's toast recipe already has built-in [data-type=warning/success/error] styling (unlike
  // Alert, which is a separate slotRecipe from Toast in v3) - v2's dynamic Alert "solid" variant
  // (used only by toasts, reading theme.semanticTokens.colors[status] at render time to pick a
  // status color) is replaced here with the same translucent-vibrancy-plus-accent-bar look, but
  // driven by a CSS var per data-type instead of a render-time branch - Athens's semantic color
  // tokens already resolve light/dark automatically, so no colorMode branching is needed. Also
  // adds "info" (Athens's 4th status, not one of v3's built-in 3).
  toast: defineSlotRecipe({
    base: {
      root: {
        bg: 'background.vibrancy',
        backdropFilter: 'blur(20px)',
        color: 'foreground.primary',
        '&[data-type=info]': {
          '--toast-accent': 'colors.info',
        },
        '&[data-type=success]': {
          '--toast-accent': 'colors.success',
        },
        '&[data-type=warning]': {
          '--toast-accent': 'colors.warning',
        },
        '&[data-type=error]': {
          '--toast-accent': 'colors.error',
        },
        _after: {
          content: "''",
          position: 'absolute',
          inset: 0,
          borderRadius: 'inherit',
          background: 'var(--toast-accent)',
          opacity: 0.1,
          zIndex: -1,
        },
      },
      title: {
        fontWeight: 'normal',
      },
      indicator: {
        color: 'var(--toast-accent)',
      },
    },
  }),
  // Default `line` variant otherwise resolves its selected-tab underline color and unselected
  // trigger color from Chakra's own default `border`/`fg` tokens, which Athens's system never
  // defines (Athens uses `separator.*`/`foreground.*` instead) - without this delta, Tabs would
  // render with Chakra's built-in light-mode-only fallback colors instead of Athens's own
  // dark/light-aware tokens. Only the two slots that read those undefined tokens need overriding;
  // everything else (sizing, layout, the `line` variant's indicator mechanics) is unchanged from
  // Chakra's default recipe (see node_modules/@chakra-ui/react/dist/esm/theme/recipes/tabs.js).
  tabs: defineSlotRecipe({
    base: {
      list: {
        borderColor: 'separator.divider',
      },
      trigger: {
        ...touchTarget,
        color: 'foreground.secondary',
        _selected: {
          color: 'foreground.primary',
          _horizontal: {
            '--indicator-color': 'colors.link',
          },
        },
      },
    },
  }),
}

const config = defineConfig({
  // Preserve Athens's application-wide v2 theme styles. These are configuration-level
  // `globalCss` in Chakra v3 (not `theme.styles.global`), so omitting this block leaves
  // --app-height undefined and causes the main layout to collapse to its content height.
  globalCss: {
    // The room for the bar at the bottom. Rules, not effects: they hold as soon
    // as a bar is in the document, before anything measures what is left.
    ':root:has(.navigation-bar)': {
      '--bottom-bar-height': 'var(--navigation-bar-height)',
    },
    // The bar that a theme can put at the bottom of a wide screen. What the theme has behind
    // its panels goes on behind the bar.
    ':root:has(.parts-bar)': {
      '--bottom-bar-height': 'calc(var(--parts-bar-height) + 2 * var(--parts-bar-gap) + var(--safe-area-inset-bottom))',
      '--layout-height': 'var(--screen-height)',
    },
    ':root:has(.editing-bar)': {
      '--bottom-bar-height': 'var(--editing-bar-height)',
    },
    ':root:has(.dictation-bar)': {
      '--dictation-room': '4rem',
    },
    // LinkOffers writes its height. It is never there together with the bar.
    ':root:has(.link-offers)': {
      '--dictation-room': 'calc(var(--link-offers-height, 0px) + 0.75rem)',
      // So that the last block of a page can be scrolled above the card.
      '--link-offers-room': 'var(--dictation-room)',
    },
    '::highlight(link-offer-picked)': {
      textDecoration: 'underline 2px var(--link-offer-line)',
    },
    '::highlight(link-offer-other)': {
      textDecoration: 'underline dashed 2px var(--link-offer-line)',
    },
    // Icons take the weight of their lines from the theme.
    'svg.tabler-icon': {
      strokeWidth: 'var(--athens-icon-weight)',
      strokeLinecap: 'var(--athens-icon-ends)',
    },
    // Chakra declares its tokens again on `.chakra-theme`, so inside these they follow the
    // properties set here. A menu, and the page's line, can have letters of their own.
    '.menu-letters': {
      '--athens-font': 'var(--athens-font-menu)',
      fontFamily: 'var(--athens-font-menu)',
      '--athens-text': 'var(--athens-menu-text)',
      '--athens-text-quiet': 'var(--athens-menu-text-quiet)',
      color: 'var(--athens-menu-text)',
    },
    '.menu-surface': {
      backgroundColor: 'var(--athens-menu)',
      backgroundImage: 'var(--athens-menu-image)',
    },
    '.line-surface': {
      '--athens-text': 'var(--athens-line-text)',
      '--athens-text-quiet': 'var(--athens-line-text-quiet)',
      color: 'var(--athens-line-text)',
    },
    // A page inside a menu, such as an item of the right sidebar.
    '.page-surface': {
      '--athens-text': 'var(--page-text)',
      '--athens-text-quiet': 'var(--page-text-quiet)',
      '--athens-font': 'var(--page-font)',
      '--athens-title-size': 'min(var(--page-title-size), 1.875rem)',
      '--athens-title-rule-height': '0px',
      '--athens-page-width': 'none',
      fontFamily: 'var(--page-font)',
      color: 'var(--page-text)',
    },
    // Over the page, the menu has no page to reach.
    '@media (max-width: 767.98px)': {
      '.menu-surface': {
        '--athens-current-end': 'var(--menu-gutter)',
        '--athens-current-curve': '0px',
        '--athens-current-corner': 'var(--athens-corner-small)',
      },
    },
    ':root': {
      '--menu-gutter': '0.625rem',
      '--parts-bar-height': '4.5rem',
      '--parts-bar-gap': 'clamp(0px, var(--athens-bar-gap), 3rem)',
      '--layout-height': 'var(--app-height)',
      // On a phone all of the app scrolls, on a wide screen the page scrolls in its panel.
      '--main-height': 'auto',
      '--panel-gap': '0px',
      '--panel-edge': '0px',
      '--panel-corner': '0px',
      '--menu-frame': 'none',
      '--page-frame': 'none',
      '--panel-shadow': '0 0 transparent',
      '--panel-height': 'calc(var(--app-height) - 2 * var(--panel-gap))',
      '--backdrop': 'var(--athens-page-image), var(--athens-page)',
      '--page-font': 'var(--athens-font)',
      '--page-title-size': 'var(--athens-title-size)',
      '--page-text': 'var(--athens-text)',
      '--page-text-quiet': 'var(--athens-text-quiet)',
      '--navigation-bar-height': 'calc(48px + var(--safe-area-inset-bottom))',
      '--bar-with-words': 'calc(var(--navigation-bar-height) + 8px)',
      // On top of a keyboard it is not at the edge of the screen.
      '--editing-bar-height':
        'calc(48px + max(0px, var(--safe-area-inset-bottom) - var(--keyboard-inset)))',
      // Written by useVisualViewport when an on-screen keyboard covers the
      // bottom of the page; the app fits above it.
      '--keyboard-inset': '0px',
      // The height of the bar in the document; the rules above set it. Nothing
      // scrolls or opens underneath the bar, since --app-height leaves it out.
      '--bottom-bar-height': '0px',
      '--link-offer-line': 'var(--athens-badge)',
      // What the messages leave free over that for the dictation bar or the offered links.
      '--dictation-room': '0px',
      '--link-offers-room': '0px',
      '--touch-target': '44px',
      // A line of a block's text, and the row that it and its controls are in
      // (components/Row).
      '--row-line': 'calc(var(--athens-text-size) * var(--athens-text-line))',
      '--row-height': 'var(--row-line)',
      '@media (pointer: coarse)': {
        '--row-height': 'var(--touch-target)',
      },
      // What the keyboard leaves, for overlays that cover the bottom bar.
      '--screen-height': 'calc(100vh - var(--keyboard-inset))',
      '--app-height': 'calc(var(--screen-height) - var(--bottom-bar-height))',
      // The one place env() safe-area insets are read (display cutouts, the
      // gesture bar; viewport-fit=cover in index.html). Everything that has to
      // stay clear of an edge uses these, so a test can override them.
      '--safe-area-inset-top': 'env(safe-area-inset-top, 0px)',
      '--safe-area-inset-right': 'env(safe-area-inset-right, 0px)',
      '--safe-area-inset-bottom': 'env(safe-area-inset-bottom, 0px)',
      '--safe-area-inset-left': 'env(safe-area-inset-left, 0px)',
      '@supports (height: 100dvh)': {
        '--screen-height': 'calc(100dvh - var(--keyboard-inset))',
      },
    },
    // On a wide screen the menu, the page and the right sidebar can be panels with space
    // around them. The line lies over the top of the first two.
    '@media (min-width: 768px)': {
      ':root': {
        '--main-height': 'var(--panel-height)',
        // Never so wide that the parts have no room.
        '--panel-gap': 'clamp(0px, var(--athens-gap), 3rem)',
        '--panel-edge': 'clamp(0px, var(--athens-panel-edge), 2rem)',
        '--menu-frame': 'var(--athens-menu-frame)',
        '--page-frame': 'var(--athens-page-frame)',
        '--panel-corner': 'var(--athens-panel-corner)',
        '--panel-shadow': 'var(--athens-panel-shadow)',
        '--backdrop': 'var(--athens-backdrop-image), var(--athens-backdrop)',
      },
    },
    'html, body': {
      bg: 'background.floor',
      color: 'foreground.primary',
      lineHeight: '1.5',
      height: 'var(--app-height)',
      fontFamily: 'default',
    },
    // Design-language principle: motion honors reduced-motion preferences.
    // One rule here replaces per-component handling.
    '@media (prefers-reduced-motion: reduce)': {
      '*, *::before, *::after': {
        animationDuration: '0.01ms !important',
        animationIterationCount: '1 !important',
        transitionDuration: '0.01ms !important',
        scrollBehavior: 'auto !important',
      },
    },
    '*::-webkit-scrollbar': {
      background: 'background.basement',
      width: '0.5rem',
      height: '0.5rem',
    },
    '*::-webkit-scrollbar-corner': {
      bg: 'background.basement',
    },
    '*::-webkit-scrollbar-thumb': {
      bg: 'background.upper',
      borderRadius: 'full',
    },
    '#chakra-toast-manager-top-right, #chakra-toast-manager-top, #chakra-toast-manager-top-left': {
      margin: '3rem 1rem',
    },
    mark: {
      background: 'gold',
      color: 'goldContrast',
      padding: '0 0.2em',
      borderRadius: 'sm',
    },
  },
  theme: {
    tokens: {
      radii: toTokenGroup(radii),
      fonts: toTokenGroup(fonts),
      sizes: toTokenGroup(sizes),
    },
    semanticTokens,
    textStyles: {
      // The small uppercase label above a value (Settings, definition lists).
      overline: {
        value: {
          fontSize: '0.6875rem',
          fontWeight: '600',
          letterSpacing: '0.05em',
          textTransform: 'uppercase',
        },
      },
    },
    layerStyles,
    recipes,
    slotRecipes,
  },
})

export const theme = createSystem(defaultConfig, config)

export { buttonIconFontSize }
