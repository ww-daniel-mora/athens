# Athens UI review checklist

## Surface inventory

- Inline block or primary page
- Creation and editing
- Saved/read-only state
- Block reference and zoomed view
- Left and right sidebars
- Query table, board, or other aggregate view
- Empty, loading, error, and permission states

## Interaction inventory

- Pointer, keyboard-only, and screen-reader names
- Focus entry, progression, restoration, and escape
- Fast repeated input and interrupted transitions
- Validation near the cause with a recovery path
- Long text, dense metadata, and layout at narrow viewport widths
- Dark theme and `prefers-reduced-motion`

## Pointer and touch mode

- Input-mode decisions (`(pointer: coarse)` vs. mouse) are gated on
  `matchMedia('(pointer: coarse)')`, never on viewport width — see
  `doc/adr/0028-mobile-responsive-web.md`
- Every interactive control has a touch target of at least 44×44 CSS
  pixels (WCAG 2.5.5, Apple HIG)
- No affordance or information is hover-only; every hover-revealed action
  has a tap-reachable equivalent
- Free-text inputs set `inputmode`/`enterkeyhint` matching what submitting
  does
- Any programmatic `.focus()` call defends against Zag-js's focus-timing
  ambiguity (chakra-ui/zag#2755) — see `focus-config-step!`'s
  `setTimeout` pattern

## Evidence

- Repository-owned Pencil source and exported review image
- Ladle stories covering the state matrix
- Targeted Playwright behavior test with no fixed delays
- Mobile-device Playwright pass (`playwright.mobile.config.ts`) for any
  surface with new or changed interaction, not only new layout
- Visual snapshot where layout is material
- Accessibility assertions for changed controls, plus `test/e2e/a11y.spec.ts` (axe-core, light and dark) for shared chrome
- Dark-theme visual snapshot of any changed surface
- Isolated-backend boot check
