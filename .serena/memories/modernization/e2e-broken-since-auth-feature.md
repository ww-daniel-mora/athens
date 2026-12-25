# e2e suite / boot-check nav never appeared - FIXED (was: pre-existing, undiagnosed)

**Status: fixed**, commit `35c58d9c`. Originally documented as a known,
out-of-scope-for-modernization gap; the user asked to actually fix it
("update the test flow to work"), so it's done.

Root cause (unchanged from the original diagnosis): the password-login
feature (`AUTH_DESIGN.md` Stages 2-5, commits `e3508bba`..`90b9e020`)
changed app boot to require an authenticated session before the nav
renders - `athens.boot` dispatches `:auth/check-session-then-boot` before
`:remote/connect!`; on a 401 `athens.views` reactively swaps to the
login/bootstrap page instead of showing the app. Neither
`test/e2e`'s Playwright fixtures nor `scripts/playwright-boot-check.mjs`
ever authenticated, so the nav selector
(`[aria-label="Show navigation"]`) never appeared, regardless of which
dependency versions were in play. The `e2e` CI job is enabled (not
commented out) in `.github/workflows/build.yml`, so this had very likely
been silently red on every push since Stage 5 (`0e47e627`) landed.

**Fix**: both `test/e2e/utils.ts`'s `waitForBoot` and
`scripts/playwright-boot-check.mjs` now call `POST /auth/bootstrap`
(fresh backend - creates the first admin account with no invite step,
see `web/auth.clj`'s `bootstrap-handler`) or fall back to
`POST /auth/login` (a backend that's already been bootstrapped by an
earlier spec/run - the whole e2e suite shares one backend process per
`playwright.config.ts`'s `webServer` config) via `page.request` *before*
`page.goto('/')`/navigating. This sets the ring session cookie in the
browser context ahead of time, so the boot-time `/auth/session` check
succeeds immediately. Done via the API, not the login form's UI, since
authenticating is test *setup* here, not the thing any of these specs are
actually testing.

Test credentials used (fixed, not secret - this only ever runs against
disposable in-memory/isolated backends): `e2e@athens.test` /
`e2e-test-password-not-for-real-use`.

**Verified**: full `test/e2e` suite green (11 passed, 1
flaky-but-passed-on-retry - a pre-existing resource-contention timing
issue, already documented in `playwright.config.ts`'s own comments,
unrelated to auth). `playwright-boot-check.mjs` now genuinely reports
`navAppeared: true` across repeated runs against a fresh
`isolated-backend.sh` instance - the 401 that used to be error #3 of 4 is
gone; only the 3 known pre-existing React 18 `createRoot`/`findDOMNode`
deprecation warnings remain (Reagent 1.3/React 18 mismatch, tracked for
Phase F).

**Going forward**: the plan's literal verification bar (`navAppeared:
true`, full e2e green) is reachable again - no more need for the
"error-count-vs-baseline" workaround `plans/archive/MODERNIZATION_LEARNINGS.md`'s Phase
D entry introduced. Use `playwright-boot-check.mjs`/e2e normally for
Phases E onward.

See `plans/archive/MODERNIZATION_LEARNINGS.md`'s Phase D entry (superseded by this fix)
and `mem:modernization/plan-v2-overview`.
