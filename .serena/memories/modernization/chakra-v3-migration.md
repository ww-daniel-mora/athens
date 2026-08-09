# Chakra UI v2→v3 migration (Phase G) — key technical findings

Full narrative in `MODERNIZATION_LEARNINGS.md`'s Phase G entry. This is the greppable index.

## Status as of 2026-08-01 (end of session)
Phase G is functionally complete. App boots cleanly (5/5 clean `playwright-boot-check.mjs`
runs), every reachable interactive component (block/reaction/comment/Kanban/notification
menus, Query's radio menu, Taskbox's status menu, the tasks widget popover, the full Settings
modal, the graph view's settings panel, the login/bootstrap page, All Pages/query tables) has
been fixed to v3's compound API and verified live via Playwright interaction. The theme.js
`components`→`recipes`/`slotRecipes` conversion (previously the one big deferred item, see
"Explicitly deferred" below — now DONE, not deferred) is also complete: Accordion, Breadcrumb,
Button, Divider→`separator`, FormLabel→`field`, Menu, Modal→`dialog`, Popover, Spinner, Switch,
Table, Tooltip, Alert, plus a new `toast` slotRecipe (v2's dynamic per-status Alert-variant
function has no v3 equivalent - replaced with a CSS-var-per-`data-type` approach instead, see
MODERNIZATION_LEARNINGS.md). `SimpleAvatar.tsx` now replicates v2's `makeAvatarColor` contrast
fallback directly (moved out of the theme system entirely, since v3 recipes can't be
prop-aware functions the way v2's `baseStyle` could).

**Important verification-infrastructure finding, not a Chakra bug**: `playwright`/
`@playwright/test` were pinned at `^1.17.1` (Chromium 98, late 2021) — too old to parse CSS
`@layer` or native nesting, both of which Chakra v3's entire styling engine depends on. Every
"verified live" claim made before this was fixed could only ever have confirmed DOM
structure/interactivity, never actual visual styling (Chakra's CSS was silently failing to
parse in the test browser the whole time). Bumped to `^1.62.1` + fresh `npx playwright install
chromium` — full narrative and the debugging trail in MODERNIZATION_LEARNINGS.md. Re-verify
anything that later needs "does this look right" evidence using the NEW browser; screenshots/
computed-style checks taken before this fix in this session's history are not meaningful
evidence of visual correctness, only of DOM/interactivity correctness.

## How to detect a broken v2→v3 API before it crashes at runtime
```js
node -e "const c = require('@chakra-ui/react'); const v = c.X; console.log(typeof v, v?.$$typeof)"
```
- `typeof === 'object'` with `$$typeof` = `Symbol(react.forward_ref)` → real, usable component.
- `typeof === 'function'` → real, usable component (e.g. `Dialog.Root`, `Menu.Root`).
- `typeof === 'object'` with NO `$$typeof`, just plain keys → a **namespace** (e.g. `Menu`,
  `Dialog`, `Avatar`, `Breadcrumb`, `Popover`, `Field`, `Alert`, `Tooltip`, `Collapsible`,
  `List`). Using it directly as a JSX tag (`<Menu>`) throws "Element type is invalid... got:
  object" — always check namespace-vs-component before assuming a top-level export works.
- `typeof === 'undefined'` → removed entirely (e.g. `Divider`, `useColorMode`, `useToast`,
  `useOutsideClick`, `useTheme`, `useMergeRefs` as a hook, `FormControl`, `MenuButton`,
  `MenuList`, `ModalOverlay`).
- Trap: some namespaces have sibling flat exports that STILL work standalone (`BreadcrumbItem`/
  `BreadcrumbLink` work even though `Breadcrumb` itself doesn't; `MenuItem`/`AlertTitle`/
  `AlertDescription`/`PopoverTrigger`/`PopoverContent`/`PopoverBody` work even though `Menu`/
  `Alert`/`Popover` roots don't). No consistent rule — check each one.

## Compound API cheat sheet (v2 flat → v3 Namespace.Part)
- `Modal`/`AlertDialog` → `Dialog.Root/.Backdrop/.Positioner/.Content/.Header/.Body/.Footer/
  .CloseTrigger`, `role="alertdialog"` for the alert variant. `isOpen`→`open`, `onClose`→
  `onOpenChange` (fires on BOTH open and close — guard `if (!details.open)`).
  `leastDestructiveRef` (ref object) → `initialFocusEl` (a `() => element` getter fn).
- `Menu`/`MenuButton`/`MenuList`/`MenuGroup`/`MenuDivider` → `Menu.Root/.Trigger(asChild)/
  .Positioner/.Content/.Item(needs `value` prop, REQUIRED)/.ItemGroup/.ItemGroupLabel/
  .Separator`. `MenuItem` alone still works as a flat import. No more render-prop children
  (`{({isOpen}) => ...}`) — dropped, no replacement.
- `Popover` → `PopoverRoot` + `PopoverPositioner` (new, wrap Content in it) — but
  `PopoverTrigger`/`PopoverContent`/`PopoverBody`/`PopoverHeader`/`PopoverFooter`/`PopoverArrow`
  still work as flat imports, only Root+Positioner are namespace-only.
  `closeOnBlur`→`closeOnInteractOutside`, `returnFocusOnClose`→`restoreFocus`.
- `Tooltip` → `Tooltip.Root/.Trigger(asChild)/.Positioner/.Content/.Arrow`. No flat form at
  all. Built a reusable wrapper: `src/js/components/utils/SimpleTooltip.tsx`
  (`<SimpleTooltip label={...}>{child}</SimpleTooltip>`, same call shape as v2).
- `Avatar` → `Avatar.Root/.Fallback/.Image/.Icon`. `AvatarGroup` unaffected. Built
  `src/js/components/utils/SimpleAvatar.tsx` (`<SimpleAvatar name={...} bg={...}/>` →
  `Avatar.Root > Avatar.Fallback name=`).
- `FormControl`/`FormLabel`/`FormHelperText`/`FormErrorMessage` → `Field.Root/.Label/
  .HelperText/.ErrorText`.
- `Collapse` → `Collapsible.Root/.Content`, `in={bool}` → `open={bool}` on Root.
- `Breadcrumb` (root only) → `BreadcrumbRoot`. `Divider` → `Separator`. `UnorderedList` →
  `ListRoot` (or `List.Root`), `ListItem` still flat.

## Renamed props (mechanical, not structural)
`colorScheme`→`colorPalette` · `isActive`/`isDisabled`/`isRequired`/`isOpen` boolean props →
`data-active` (real: `active` condition is `&:is(:active,[data-active])`) / `disabled` /
`required` / `open` · `spacing`→`gap` (Stack/VStack/HStack) · `icon=`/`leftIcon=`/`rightIcon=`
props → pass as JSX children instead · `sx`→`css` · `useMergeRefs`→`mergeRefs` (plain fn now,
not a hook, safe to call every render).

## Removed hooks with no direct replacement
- `useColorMode` — v3 has NO internal color-mode state. `_dark`/`_light` resolve from a plain
  `.dark`/`.light` CSS class (`defaultConfig.conditions.dark` = `.dark &, .dark
  .chakra-theme:not(.light) &`). Athens's own `athens.util/app-classes` + `switch-body-classes`
  now toggle `.dark`/`.light` on `document.body` alongside its pre-existing `is-theme-dark`/
  `is-theme-light` classes (two independent class systems coexisting on purpose).
- `useToast`/`createStandaloneToast` → `createToaster(opts)` (a plain store, `.create`/
  `.update`/etc.) + `<Toaster toaster={store}/>` (a real component, NEEDS `ChakraProvider`
  ancestor — unlike v2's `ToastContainer` which was deliberately rendered outside the provider
  in `views.cljs`, now moved inside). Shared store lives in
  `src/js/components/utils/toaster.ts` so both CLJS (`athens.util`) and TSX
  (`AppToolbar.tsx`) dispatch to the same instance/renderer. No more per-toast `position`
  override (fixed per-toaster at creation) — known accepted regression on one toast.
- `useOutsideClick` → replace inline with a `document.addEventListener('mousedown', ...)`
  effect checking `!ref.current.contains(event.target)`.
- `useTheme` → no render-time full-theme-object access. Use `useToken(scale, [token])` for
  specific values in components, or read raw `{default, _dark}` data directly for things
  entirely outside Chakra's styling system (see `rawSemanticTokens.ts` below).

## Two build-blocking toolchain bugs unrelated to Chakra APIs
1. **Closure Compiler can't transpile private class fields** (`#type;`) in
   `@internationalized/date` (a transitive dep via `@ark-ui/react`, pulled in regardless of
   whether date components are used). Fixed via `patch-package` deleting the (functionally
   inert, TS-only-brand) field from both `.cjs`/`.mjs` — `patches/@internationalized+date+*.patch`,
   `postinstall: patch-package` in `package.json`.
2. **`babel-plugin-styled-components`'s `cssProp` (on by default) intercepts Chakra v3's own
   `css=` prop** and tries to inject a `styled-components` import (never a real dependency
   here). Fixed with `{cssProp: false}` option in `babel.config.js`. Only surfaces AFTER
   renaming `sx=`→`css=` across `src/js/components` — invisible before that rename.
3. **A TSX file cannot import anything outside `src/js/components/`** — Babel's `yarn
   components` step only compiles that directory to `src/gen/components/`, and does not
   rewrite relative import paths for the source→output directory shift. A file needing shared
   data from outside (e.g. `theme.js`'s raw color/shadow values) must have that data live
   INSIDE `src/js/components/` instead — see `src/js/components/theme/rawSemanticTokens.ts`
   (now the actual source of truth; `theme.js` imports FROM it, not the reverse).
4. Closure Compiler also hard-crashes (`IllegalStateException` in `Es6RewriteModules.
   createExportsObject`) on a bare pass-through re-export of an imported binding
   (`export { importedName }`). Just don't do that shape — assign through a local computation
   or restructure which file owns the data instead.

## Debugging technique that actually worked
Playwright's `msg.text()` on React's error `console.error` calls returns literal unsubstituted
`%o`/`%s` format placeholders — the component name is NOT recoverable that way (confirmed by
resolving full `msg.args()` via `jsonValue()` too — still no name). What DID work: dump
`document.body.innerText` (or a screenshot) after boot and look for which `ErrorBoundary`
fallback text rendered (e.g. `Page.tsx`'s literal `"I broke"` fallback) — tells you which
page-level boundary caught it, narrowing down to which component tree to inspect next.

## Two more real lessons from the interaction-testing follow-up pass

1. **Check for real callers before fixing anything "shared."** First attempt fixed
   `mapActionsToMenuList.tsx`/`mapActionsToButtons.tsx` before checking - both are
   effectively dead (zero real callers with populated data). Always `grep` for actual callers
   before investing fix effort, even for files that look like shared infrastructure.
2. **`*Trigger` components (PopoverTrigger, Menu.Trigger, Dialog.CloseTrigger, Tooltip.Trigger)
   need explicit `asChild` or they render their OWN wrapping DOM element** (a `<button>` for
   Popover/Menu triggers) - nesting a real `<IconButton>`/`<Button>` inside one without
   `asChild` produces "`<button>` cannot be a descendant of `<button>`", a bug the
   `$$typeof`-existence-check technique is blind to (the component is valid either way - only
   live DOM inspection catches this). `left_sidebar/tasks.cljs`'s PopoverTrigger was missed
   this way; swept every other Trigger usage afterward and confirmed it was the only one.

## A real pre-existing bug found (NOT caused by this migration, NOT fixed here)

`graph.cljs`'s graph settings panel (Accordion, later Collapsible) throws a continuous React
"Maximum update depth exceeded" loop the moment the panel is even rendered - confirmed via
isolated testing that this reproduces from `graph-root`/`ForceGraph2D` ALONE, with the controls
panel removed from the tree entirely (reproduces MORE, not fewer, errors). Unrelated to Chakra
v3, Accordion, or Collapsible - likely `react-force-graph-2d`'s continuous d3-simulation
re-renders interacting badly with something under React 19. A real, separate, flagged-to-user
bug worth its own investigation - not fixed as part of Phase G.

Also fixed one real but unrelated bug noticed along the way: `graph-root`'s `ForceGraph2D`
`:ref` was an inline lambda recreated every render (React re-invokes `:ref` callbacks when
their identity changes, even if the instance hasn't) - swapping a reactive `r/atom` on every
render. Moved to a stable binding. Confirmed via testing this does NOT explain the loop above.

## Real, flagged-not-fixed e2e flake found this session (see MODERNIZATION_LEARNINGS.md)
`block-context-menu.spec.ts` reproducibly times out in `deleteCurrentPage`'s click on the left
sidebar's "Find or Create a Page" button (`element is not stable`/`detached from DOM`) - traced
to `test/e2e/utils.ts`'s `waitForBoot` returning before the WS handshake/DB-dump load finishes
(a pre-existing race, not caused by this session's work). `left_sidebar/core.cljs` and
`athena.cljs` were never touched by any Phase G pass - both still have stale v2 props
(`:spacing`, `:rightIcon`, `:isActive` - all silent no-ops, invisible to the boot-clean loop).
Not root-caused further or fixed - flagged for a future session, same treatment as the
ForceGraph2D loop below.

## Remaining known gaps (small, not blocking)
- `mapActionsToMenuList.tsx`/`mapActionsToButtons.tsx`/`Block/Actions.tsx` were confirmed to
  have zero real callers (dead code) - left as-is rather than polished further, per the
  "don't spend effort on unreachable code" lesson above.
- Boolean-prop renames (`isActive`/`isDisabled`/etc.) were fixed everywhere actually hit during
  the boot-clean + interaction-testing sweep, not verified via an exhaustive repo-wide grep -
  a stray untouched one would silently no-op, not crash, so low risk if any remain.
- `graph.cljs`'s pre-existing `ForceGraph2D` "Maximum update depth exceeded" loop (see below) -
  real, flagged, intentionally out of Phase G's scope.
- The `toast` recipe's per-status coloring only covers `info`/`success`/`warning`/`error`
  (matching Athens's 4 statuses) via `data-type` - not deeply visually verified against v2's
  exact toast look pixel-for-pixel, only confirmed to compile/apply correctly post-Playwright-fix.
