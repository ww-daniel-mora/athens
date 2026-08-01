import { createSystem, defaultConfig, defineConfig } from '@chakra-ui/react'
import { spacing } from './spacing'
import { semanticTokensV2Shape } from '../components/theme/rawSemanticTokens'

// Chakra UI v3 migration (see DEPENDENCY_MODERNIZATION_PLAN.md Phase G).
//
// v2's extendTheme() is gone - v3 uses createSystem(defaultConfig, defineConfig({theme: {...}}))
// instead, with several shape changes:
//   - semantic tokens: {default: X, _dark: Y} (v2) -> {value: {_light: X, _dark: Y}} (v3).
//     toSemanticTokenValue() below converts Athens's existing {default, _dark} data at module
//     load time rather than hand-editing every entry - the data itself (colors/shadows) is
//     unchanged from before this migration.
//   - per-component style overrides (v2's "components": {ComponentName: {baseStyle, variants,
//     sizes}}) become v3 "recipes"/"slotRecipes" (defineRecipe/defineSlotRecipe), which have a
//     materially different API (no theme-aware style functions the way v2's variant fns did -
//     see e.g. the old Alert "solid" variant, which read theme.semanticTokens.colors[status] at
//     render time). NOT YET PORTED - deferred to a follow-up pass so the app can boot and be
//     verified end-to-end on v3 first, rather than blocking on a full line-by-line conversion of
//     what was ~720 lines of v2 component config. Components fall back to Chakra v3's own
//     default recipes for now, which is a real, known styling gap versus the old custom look,
//     not a silent regression - see MODERNIZATION_LEARNINGS.md's Phase G entry.

const buttonIconFontSize = {
  xs: "16px",
  sm: "20px",
  md: "24px",
  lg: "32px",
}

const shadows = {
  focusLight: '0 0 0 3px #0071DB',
  focusDark: '0 0 0 3px #498eda',

  focusInsetLight: 'inset 0 0 0 3px #0071DB',
  focusInsetDark: 'inset 0 0 0 3px #498eda',

  page: '0 0.25rem 1rem #00000055',
}

const fonts = {
  body: '-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Oxygen-Sans,Ubuntu,Cantarell,"Helvetica Neue",sans-serif',
  default: '-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Oxygen-Sans,Ubuntu,Cantarell,"Helvetica Neue",sans-serif',
  code: 'ui-monospace, Menlo, Monaco, "Cascadia Mono", "Segoe UI Mono", "Roboto Mono", "Oxygen Mono", "Ubuntu Monospace", "Source Code Pro","Fira Mono", "Droid Sans Mono", "Courier New", monospace;',
}

const radii = {
  none: '0',
  sm: '0.25rem',
  md: '0.5rem',
  lg: '1rem',
  full: '9999px',
}

const layerStyles = {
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

// v2 semantic token shape: {default: X, _dark: Y}.
// v3 semantic token shape: {value: X} (single value) or {value: {_light: X, _dark: Y}}
// (condition-based) - see @chakra-ui/react's own theme/semantic-tokens/colors.js for the
// authoritative example this matches.
const toSemanticTokenValue = (entry) => {
  const { default: base, ...conditions } = entry
  const hasConditions = Object.keys(conditions).length > 0
  return { value: hasConditions ? { _light: base, ...conditions } : base }
}

const toSemanticTokenGroup = (group) =>
  Object.fromEntries(Object.entries(group).map(([key, entry]) => [key, toSemanticTokenValue(entry)]))

const semanticTokens = {
  shadows: toSemanticTokenGroup(semanticTokensV2Shape.shadows),
  colors: toSemanticTokenGroup(semanticTokensV2Shape.colors),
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

const config = defineConfig({
  theme: {
    tokens: {
      radii: toTokenGroup(radii),
      fonts: toTokenGroup(fonts),
      shadows: toTokenGroup(shadows),
      sizes: toTokenGroup(sizes),
    },
    semanticTokens,
    layerStyles,
  },
})

export const theme = createSystem(defaultConfig, config)

export { buttonIconFontSize }
