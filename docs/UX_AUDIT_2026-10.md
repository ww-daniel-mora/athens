# UX audit — design quality and consistency (2026-10-09)

Scope: every top-level surface of the running app (login, daily notes, a
content page with references, All Pages, Graph, Athena search, slash menu,
Help, notifications, Settings), in light and dark at 1440×900, plus an
iPhone-13-sized mobile pass. Captured against `scripts/isolated-backend.sh`
on `modernization` @ `d38a08ec` with all instance features on. Code sweep
covered `src/js/components/**` and `src/cljs/athens/**`.

Method: lenses from the research below — the installed `design-review`
rubric (hierarchy → type/color → surfaces → composition → states → structure),
Vercel's Web Interface Guidelines categories, and an axe-core run on every
screen. Judged against Athens's own intent in `ATHENS_DESIGN_LANGUAGE.md`
("calm, precise thinking surface; quiet chrome"), not a generic ideal.

**Verdict: not approved.** The foundations are better than most generated
UI: one neutral system-font palette, a real semantic token layer, almost no
raw hex outside the token file, a canonical focus ring. What holds it back
is consistency at the edges: dark mode has unreadable controls, the
"tertiary" text tier fails contrast by design, the overlays (Help,
notifications, Athena, Settings) each use a different structure, and
interactive buttons have no hierarchy.

---

## Status (updated after Phases 0-2)

Fixed in `4e7c52ab`, `4244f66d`, `a6d1151a`: B1, B3, B4, and B2 with one
deviation. `test/e2e/a11y.spec.ts` (axe, light and dark, five surfaces)
passes 10/10.

- **B2 deviated from the plan.** A distinct `foreground.muted` tier cannot
  exist at AA: secondary is already 5.0:1 on the floor and 4.5:1 needs about
  54% alpha. Text that used `tertiary` now uses `secondary`; `tertiary` stays
  for non-text. Hierarchy for that text comes from size and weight.
- **document-title** was a real bug, not a missing feature: the router set
  titles, and the notification badge overwrote them with a title captured
  once at load, when `index.html` had none.
- **The visual suite was already stale.** The Settings snapshot predates the
  September Settings redesign, and the Graph and task-row specs fail on their
  own locators, all before this work. Only the two new dark snapshots were
  generated; the stale light ones were left alone so the drift stays visible.
- Still open: S1-S9 (Phases 3-4) and everything under Notes.
- Full e2e on a long-lived backend showed state-pollution failures
  (accumulated `@E2E Second` pages) that pass on a fresh backend; the
  comments, undo and autocomplete specs passed 17/17 fresh.

---

### Phase 3 (consistency batch)

Done: radii and font sizes use theme tokens (S6); the Settings micro-label is
the `overline` textStyle; font weights are `medium`/`semibold`; `transition: all`
is gone and buttons ease out (S7); one global `prefers-reduced-motion` rule
replaces per-component handling of CSS transitions (framer-motion gates stay,
since they also drop transforms); the graph reads its colours from the tokens;
All Pages numbers use tabular-nums; "1 member", em dashes, "All caught up"
for both empty states, login copy in plain words, footer links point at this
repo; Athena shows one highlighted row (hover moves the selection).
Not done here: S1, S2, S4, S5, S8, S9 and the missing-page "Create" link
(Phase 4 decisions).

## Blockers

### B1. Dark mode: sidebar search button and "Athens" wordmark are invisible
Dark theme screenshots show the "Find or Create a Page" button label and
the footer "Athens" link as near-black on `#1A1A1A`.
- `src/cljs/athens/views/left_sidebar/core.cljs:51` uses `variant "outline"`,
  and the outline variant in `src/js/theme/theme.js:166` never sets
  `color`, so Chakra's default `colorPalette.fg` wins. The footer `Link` at
  `left_sidebar/core.cljs:~86` has no color either. (This is the
  "theme.js recipe gap" shape already seen once in this project.)
- Fix: give `outline` (and the Link recipe) `color: 'foreground.primary'`
  in the theme. Don't patch the two call sites. Then add a dark-mode
  visual snapshot for the left sidebar so the next recipe gap is caught.

### B2. `foreground.tertiary` is used for text and measures 1.6:1
`rawSemanticTokens.ts` defines tertiary as 20% alpha, which is 1.61:1 on
white and 1.9:1 on dark. That is far below WCAG AA (4.5:1). It's used as a
text color 17 times: section summaries in Settings ("This device only",
"0 tokens", "1 members"), the EMAIL/ROLE/VERSION micro-labels
(`settings.cljs:229-291`), `Empty.tsx`, comment timestamps
(`comments/inline.cljs`), and table placeholders. The design language
itself says "never illegibly faint helper text".
- Fix: add a real fourth text tier (`foreground.muted` ≈ 0.45 alpha, about
  4.5:1) for metadata and keep `tertiary` for non-text strokes and
  placeholders only. This is the four-step text ramp every rubric asks for;
  Athens has three steps, and one of them can't be used for text.

### B3. Status tokens contradict themselves
- `warning` equals `error` (`#D20000` / `#DE3C21`), so a warning can't look
  different from an error.
- `success._dark` is `#498eda`, which is the brand blue. In dark mode,
  "success" renders blue.
- `success` light (`#4CBB17`) is 2.49:1 on white, so it can't carry text.
- `Taskbox.tsx:62-97` sidesteps all of this with raw `blue.500`,
  `yellow.500`, `red.500`, `green.500`, `gray.500` palette colors. The task
  status colors are the one place the semantic layer is bypassed, and that
  happens because the semantic layer is wrong.
- Fix: define distinct `warning` (amber) and `success` (green) pairs that
  reach AA as text, then move `Taskbox` onto them.

### B4. axe-core: critical/serious violations on every authenticated screen
These come from shared chrome, so each one appears on every page:

| Rule | Where | Fix |
|---|---|---|
| `aria-roles` (critical) | `left_sidebar/core.cljs:45` `:role "nav"` | `"navigation"`, or `:as "nav"` |
| `button-name` (critical) ×3 | sidebar theme + settings `IconButton`s (`left_sidebar/core.cljs:99,102`), a popover trigger in the toolbar | `aria-label` + tooltip (design language: "every icon-only action has a stable accessible name") |
| `aria-allowed-attr` (critical) | popover trigger carrying `aria-expanded` on a non-button | render the trigger `asChild` on a real button |
| `aria-required-parent/children` (critical) | All Pages virtualized rows (`react-window`) have `role=row` without a `table/rowgroup` parent | put `role="rowgroup"` on the window's inner element |
| `aria-prohibited-attr` (serious) | `.comments-rail` div has `aria-label` but no role | `role="complementary"` |
| `aria-dialog-name` (serious) | Athena dialog | label it ("Search pages") |
| `document-title` (serious) | every screen, including login | set `document.title` per route (page title, "All Pages", "Settings"…) |
| `label` (critical) | the block editor `textarea` | `aria-label` such as "Block content" |
| `landmark-no-duplicate-main` | Settings over a page | the dialog shouldn't contain a second `<main>` |

There are also more icon buttons without names that axe didn't reach
because they weren't on screen: `default/view.cljs:224` (pencil), and
`left_sidebar/tasks.cljs:99` (filter).

---

## Should-fix

### S1. Overlays don't share a structure
There are four modal surfaces, and each uses a different header pattern:
- **Settings** has a title, a close button, and tabs. This is the best one;
  use it as the template.
- **Help** is pinned top-right instead of centred, with a tiny "Help" label
  above an uppercase "SYNTAX" heading and 1.5em display headings. It has
  its own typography (`help.cljs` sets `fontSize "85%"`, `"0.8em"`,
  `"1.5em"`, and radii `0.1rem/0.25rem/0.5rem`).
- **Notifications popover** has a grey header band that holds only the ✕.
  The real title ("Notifications →") sits below it in the body.
- **Athena** uses a 2.375rem light-weight input as its header
  (`athena.cljs:305`) and an IconButton positioned `absolute` with
  hand-set transitions (`athena.cljs:325`).

Fix: one `OverlayHeader` (title left, actions right, same padding, same
close button) used by all four. Help should be a centred dialog like
Settings.

### S2. No button hierarchy anywhere
Every action button is the same grey `solid` (`interaction.surface`): "Create
admin account", "Log in", "Save name", "Log out", "Create Token", "Invite",
"Return home". The primary action on the login page doesn't lead, and the
destructive "Log out" carries the same weight as "Save name". A calm UI still
needs a single primary per view.
- Fix: add a `primary` button variant (brand fill, `linkContrast` text) and a
  quiet `danger` treatment. Use primary for exactly one action per surface:
  login submit, invite, create token. Move "Log out" away from "Save name".

### S3. Same pattern, different copy and different weights
- Empty states say "All done" (assigned tasks) and "All clear"
  (notifications) for the same idea.
- Disclosure headers don't match. "Linked References" when expanded is a
  heavy full-width grey bar, while "Edited on this day" and "Unlinked
  References" are bare chevron rows. Pick one: the bare row fits "quiet
  chrome".
- "1 members" (`settings.cljs:394`) needs pluralisation.
- Copy uses " - " in place of an em dash throughout the UI ("No account
  exists on this instance yet - the first…", "treat it like a password").
- The login page explains implementation details ("CONFIG_EDN's
  :bootstrap-token"). Say where to find the token in plain words and link
  the docs.
- The 404 page says "404: Design Audit not found". Visiting
  `#/page-t/<title>` for a missing page could offer "Create *Design Audit*"
  instead of a dead end.
- The footer "Athens" link points to the dead upstream
  `athensresearch/athens` issue tracker.

### S4. Login is unthemed and its background breaks
The login/bootstrap page is always light, even with OS dark mode or the
app's dark theme. Its white panel ends at about 735px with the grey floor
showing below, at both desktop and mobile sizes, which looks like a layout
break. Fix: make the panel `minHeight: var(--app-height)`, or drop the
panel and use `background.floor` with one card. Read
`prefers-color-scheme` for the default theme (`db.cljs:74` hard-codes
`:theme/dark false`; Vercel guideline: honour `color-scheme`).

### S5. All Pages table
- The title cell's baseline sits about 10px below the numeric and date
  cells in the same row, so the row reads as two rows.
- Every column header is link-blue, which makes five accents compete.
  Headers should be `foreground.secondary`, with brand blue only on the
  sorted column.
- The table butts directly against the sidebar with no page gutter, unlike
  every other route. In dark mode it sits on a near-black band that isn't
  one of the `background.*` steps.
- Dates should use `tabular-nums`.
- Scrolling Daily Notes creates empty pages for past days, so All Pages fills
  with "October 06/07/08" rows that have 0 links. Either hide empty daily
  pages from the list or don't persist them until edited.

### S6. Ad-hoc type and radius values bypass the scale
- Radii: `sm`/`md` are used 34 times, but there are also raw `0.25rem`,
  `0.5rem`, `5px`, `8px`, `0.4rem`, `0.1rem`, `0.125rem`, `1px`, and `1000px`
  (in `Page.tsx`, `Content.tsx`, `Container.tsx`, `help.cljs`,
  `settings.cljs:250`, `comments/inline.cljs:199`, `athena.cljs:336`,
  `roam.cljs:206`). Most of these are `sm`/`md`/`full` written by hand.
- Font sizes include `0.6875rem`, `2.375rem`, `85%`, `70%`, `0.7em`,
  `0.8em`, `0.85em`, and `1.5em` outside the scale. Settings repeats the
  same micro-label style (`0.6875rem`, uppercase, `0.05em` tracking, 600)
  five times. That should be one `textStyle` (e.g. `label.overline`).
- Weights mix `bold`, `600`, `semibold`, `medium`, and `500`. Pick two
  semantic weights.

### S7. Motion
- `transition: 'all 0.15s ease-in-out'` appears in `Block/PropertyName.tsx:53`
  and `Block/Anchor.tsx:87`. Animate only the properties that change.
- `button.base` sets `transitionTimingFunction: 'ease-in-out'` app-wide. UI
  feedback should ease out.
- There is no global `prefers-reduced-motion` rule. Only five components
  handle it themselves (Madlibs, Sortable, kanban, comments). Add one
  `@media (prefers-reduced-motion: reduce)` block to `globalCss` that
  zeroes transition and animation durations. This is a design-language
  principle (#6) with no global enforcement.

### S8. Slash menu
- "Todo" and "Task" use the same checkbox icon.
- "Query" and "Board" use the same lines icon.
- "Today", "Tomorrow", and "Yesterday" use near-identical icons.
- "YouTube Em…" is truncated because the menu is too narrow for its own
  labels.
- 15 items appear in one ungrouped list.

Fix: group the items (Blocks · Dates · Embeds · People), give each item a
distinct icon, and size the menu to fit its labels. Having both Todo and
Task is also a product question: two ways to make a checkbox task.

### S9. Metadata pushed to the far edge
The block presence avatar renders at the far right of the content column,
about 700px from the block it belongs to. The page header's "Properties"
button and its two icon buttons sit at the far right, away from the title.
`ATHENS_DESIGN_LANGUAGE.md` says "avoid pushing related metadata to the
far edge of a wide page."

## Notes
- Graph colours are hard-coded (`views/pages/graph.cljs:25-32`), and the
  light highlight `#0075E1` is not `brand` (`#0071DB`). Read them from the
  tokens. Graph labels are tiny and faint.
- Athena shows two highlighted rows at once (keyboard selection and mouse
  hover), so it's unclear which one Enter will open.
- The sidebar is a lighter tone than the canvas, which is fine and
  deliberate. Its active item, though, is a much darker grey block than the
  hover state used elsewhere (`interaction.surface.active`). Compare it with
  the toolbar's open-popover state.
- Mobile: the layout works (the table drops its date columns, the drawer
  overlays). This pass found no horizontal scroll. The gear button in the
  sidebar footer did not open Settings in the mobile run. Worth a manual
  check before calling it a bug.

## What's working, and should be kept
- The semantic token layer is real. There are only ~6 raw palette uses and a
  handful of hex values outside the token file, which is unusually
  disciplined.
- There is one focus treatment (`focus`/`focusInset`), and it's used.
- The Settings dialog's two-column "label + summary | controls" layout is
  the strongest composition in the app. It's the right template for other
  forms.
- Empty states exist (assigned tasks, notifications) and use one component.
- Mobile follows ADR 0028 (pointer-based, not width-based).

---

## Research: UX tooling for Claude, and what to adopt here

| Tool | What it is | Fit for Athens |
|---|---|---|
| **`design-review` / `design-deslop` / `interface-design`** (already installed) | Severity-scored craft rubric (hierarchy → type → surfaces → composition → states → structure), with an approval bar | Used for this audit. Keep it as the review gate in `athens-ui-design-loop`. |
| **Vercel `web-design-guidelines`** (`npx skills add vercel-labs/agent-skills --skill web-design-guidelines`) | Fetches the live Web Interface Guidelines (a11y, focus, forms, motion, typography, content, dark-mode/theming, i18n, touch) and reports `file:line` findings | **Adopt.** It is code-level and complements the visual rubric. Several findings above (titles, `color-scheme`, tabular-nums, `transition: all`, ellipsis, copy) are straight from its categories. |
| **Impeccable** (pbakaus; `npx skills add pbakaus/impeccable`) | 18–23 commands: `/audit` (technical, scored /100), `/critique` (UX, scored), `/polish`, `/typeset`, `/layout`, `/quieter`, plus an anti-pattern detector CLI that also scans live URLs | **Try `/critique` and `/audit`** as a second opinion. Its taste leans expressive, so weigh it against "quiet chrome". |
| **Anthropic `frontend-design`** (official plugin) | Pushes a committed aesthetic direction; reportedly bans Inter, Roboto, and system fonts | **Don't adopt here.** It targets new and marketing UI, and its font ban conflicts with Athens's deliberate system-font stack. |
| **Emil Kowalski `review-animations`** (emilkowalski/skills) | Skeptical motion review: under 300ms, ease-out, nothing animated on high-frequency actions | **Adopt for S7** and for comments-rail and kanban motion. |
| **Playwright + axe-core** | `@axe-core/playwright` is already in `package.json` but only `tasks.spec.ts` uses it | **Adopt:** add one shared `expectNoA11yViolations(page)` helper and call it in every e2e spec's main state, light and dark. B4 would have been caught automatically. |
| **Playwright MCP / Chrome DevTools MCP** | Lets an agent drive the browser and screenshot, uses the accessibility tree | Optional. This audit used the repo's own Playwright and that was enough. |
| **Lobehub `ux-audit`** | Static layer that flags missing empty, error, and retry states | Low priority. Athens already has the states it checks for. |
| **Multi-persona "review panel" skills** | 10 parallel sub-agents playing Rams, Norman, Nielsen… | Skip. Costly, and its output largely repeats a single strict rubric. |

Suggested process change: add an axe pass and a dark-mode snapshot to the
`athens-ui-design-loop` verification step (§7). B1 and B4 are both
regressions that compile cleanly and look fine in light mode, which is the
only mode the current checks exercise.

### Sources
- Vercel Web Interface Guidelines (rules): https://raw.githubusercontent.com/vercel-labs/web-interface-guidelines/main/command.md
- web-design-guidelines skill listing: https://skillselion.com/skills/vercel-labs/agent-skills/web-design-guidelines
- Impeccable: https://impeccable.style/ · guide: https://emelia.io/hub/impeccable-ai-design-skill
- Anthropic frontend-design: https://claudelog.com/faqs/what-is-frontend-design-skill-in-claude-code/ · https://claudemarketplaces.com/skills/anthropics/claude-code/frontend-design
- Emil Kowalski skills: https://claudemarketplaces.com/skills/emilkowalski/skill/emil-design-eng · https://www.remio.ai/post/emil-kowalski-releases-design-engineer-skills-for-ai-coding-tools
- Skill roundups: https://www.firecrawl.dev/blog/best-claude-code-skills · https://pasqualepillitteri.it/en/news/576/claude-code-skills-design-uiux-guide · https://snyk.io/articles/top-claude-skills-ui-ux-engineers/
- Lobehub ux-audit: https://www.getclaudeskills.com/skills/ux-audit-lobehub
- Playwright MCP / axe workflows: https://claudemarketplaces.com/mcp/microsoft/playwright-mcp · https://claude-codex.fr/en/mcp/workflow-design-playwright/
