---
name: athens-ui-design-loop
description: Design, implement, and verify user-interface changes in Athens. Use for new or redesigned ClojureScript/Reagent and React/TSX surfaces, interaction polish, accessibility work, visual regressions, Storybook stories, Pencil (pen.dev) design artifacts, Agentation feedback, or Playwright browser verification.
---

# Athens UI Design Loop

Use one traceable loop from repository-owned design artifact to component states, application integration, and browser evidence. Treat the running application as the behavioral source of truth and the Pencil (`.pen`) file as the visual decision record.

This is the Claude Code port of `.agents/skills/athens-ui-design-loop/` (that copy targets OpenAI's agent format via `agents/openai.yaml`). Keep the two in sync if the workflow changes — same steps, different host.

## 1. Establish the surface

1. Read `AGENTS.md`, `ATHENS_DESIGN_LANGUAGE.md`, and the approved feature plan. For mobile or touch work, also read `doc/adr/0028-mobile-responsive-web.md` (mobile means Android: Firefox first, then Chrome).
2. Inventory every renderer and interaction entry point with Serena references and `rg`. Do not assume the obvious page is the whole feature.
3. Run the current app in the isolated environment and capture a baseline for each affected surface, narrow viewport, keyboard path, reduced-motion mode, and a real touch/coarse-pointer pass (device emulation or `playwright.mobile.config.ts` locally, with its `mobile-chrome`, `android-tablet` and `firefox-touch` projects, not just a resized desktop window — see `doc/adr/0028-mobile-responsive-web.md`).
4. Record existing defects separately from intended behavior. Preserve useful prior mockups under `designs/<feature>/history/`; never silently overwrite the evidence that informed a redesign.

Use the surface-and-state checklist in `references/review-checklist.md`.

## 2. Design in Pencil

1. Create or update `designs/<feature>/<feature>.pen`; keep the file in Git.
2. Derive colors, type, radii, spacing, and motion from the existing Athens semantic tokens. Add a token only when the design language truly lacks a concept.
3. Design the complete state matrix: empty, populated, focused, hover, invalid, loading, disabled, compact, narrow, dark, reduced-motion, and keyboard traversal where applicable.
4. Show the design in its actual page context, not only as a detached component.
5. Export review PNGs beside the `.pen` file. Do not begin application integration until the design review gate in the approved plan is satisfied.

The `pen` CLI (`node_modules/.bin/pen`, from `@pen.dev/cli`) is already installed in this repo — this is how `designs/tasks/tasks.pen` was built. It needs auth: `pen login` interactively, or a `PEN_CLI_KEY` env var; neither is stored in the repo, so check `pen status` before relying on it in a given environment. Typical invocation:

```
pen --in designs/<feature>/<feature>.pen --out designs/<feature>/<feature>.pen \
  --prompt "..." --agent claude --export designs/<feature>/<feature>-review.png
```

Prefer the Pencil MCP when connected (`pen interactive` also works as an ad hoc agent shell). The headless `pen`/`pencil` CLI is acceptable for deterministic export and validation. If neither is available (not authenticated, no MCP), stop at a valid HTML/Storybook exploration and report the missing design tool; do not fabricate an unvalidated `.pen` file.

## 3. Build a controlled presentation model

1. Put reusable visual and interaction behavior in controlled TSX components. Props describe state; callbacks report intent. Components must not know re-frame, DataScript, Fluree, routes, or graph schema.
2. Keep CLJS adapters thin: subscribe, normalize domain data, dispatch callbacks, and preserve existing public behavior.
3. Reuse the same primitive across inline, reference, zoom, sidebar, table, and board surfaces. Use explicit density/context variants instead of forks.
4. Prefer semantic HTML and accessible names. Preserve focus visibly, keep targets usable, and make every pointer action available by keyboard.
5. Motion must communicate a state change, remain interruptible, avoid fixed coordination delays, and honor `prefers-reduced-motion`.

## 4. Make states reviewable in Storybook

Create colocated `*.stories.tsx` stories before wiring the component through every CLJS surface. Include the state matrix and realistic long-content cases. `.storybook/preview.tsx` gives every story the Athens theme. Each story is a test: it must render, pass the accessibility checks and run its `play` function.

Use interaction callbacks and controlled story state so editing, menus, validation, and keyboard traversal can be reviewed without a backend. Run `yarn storybook:test` before application integration; a story that only renders the happy path is incomplete.

## 5. Integrate through CLJS adapters

1. Use Serena references to enumerate the call surface before edits.
2. Preserve graph schema, feature flags, commands, route contracts, and backend APIs unless the approved plan explicitly changes them.
3. Convert domain values once at the adapter boundary. Avoid parallel presentation models that can drift.
4. Replace the old renderer at all inventoried surfaces, then remove superseded code and comments. Leave no dead compatibility path for unreleased test-only behavior.
5. Make focus and async transitions event- or lifecycle-driven. Never coordinate correctness with arbitrary sleeps or timeout guesses.

## 6. Gather feedback in the running app

Mount Agentation only in a debug/development build. It must not ship in production, emit telemetry, or become a runtime dependency of feature code. Resolve annotations against source locations, then delete or close them once addressed.

Open the app with `?agentation=1`, or set `localStorage['athens.agentation.enabled'] = 'true'` for a persistent review session (per `designs/tasks/README.md`'s precedent).

At the running-app review gate, present the exact isolated URL plus a concise list of implemented states and any deliberate deviation from the Pencil artifact.

## 7. Verify proportionally

For browser-reachable work, run in this order:

1. `npm run components` after TSX changes.
2. `scripts/preflight-check.sh`.
3. `scripts/shadow-rebuild.sh app 240`.
4. `scripts/isolated-backend.sh start`.
5. `scripts/playwright-boot-check.mjs http://localhost:3013 3`.
6. Targeted Playwright interaction tests, then cross-browser coverage for changed interactions, and a mobile-device pass (`npm run client:e2e:mobile`: `mobile-chrome`, `android-tablet`, `firefox-touch`) for any surface with new or changed interaction, not pure layout.
7. `yarn storybook:test`, visual snapshots (light **and dark**), accessibility assertions, narrow viewport, dark theme, and reduced motion. Run `test/e2e/a11y.spec.ts` (axe-core over every top-level surface, both themes) for any change to shared chrome, theme recipes, or tokens; a recipe gap that only shows in dark mode compiles cleanly and looks fine in light.
8. `scripts/isolated-backend.sh stop`.

Assert observable state rather than sleeping. A single timeout on this machine is suspect; reproduce it alone before classifying it. Compile success is never browser-runtime proof.

## 8. Hand off durable evidence

Commit small, independently verifiable phases. Include the `.pen` source, exported review image, stories, tests, and updated design-language decisions with the implementation they explain. Report verification commands and results, unresolved risks, and any dirty-tree work that remains.
