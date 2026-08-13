# Pressure-testing the SecureStore implementation against the plan and the original goal

Independent review of the SecureStore work (`76de396c` through `1dbcc723`,
112 files / +8333 / -2242) against `SECURE_STORE_PLAN_V2.md`, `docs/AUTH_DESIGN.md`,
and — most importantly — the actual problem that started this: credentials
were being broadcast live to every connected client and durably logged in
Fluree's event history. Findings are based on reading the real code and
running the real test suite, not the plan documents' own claims.

## Headline finding: the original vulnerability's historical exposure was never remediated (severity update below)

**The going-forward fix is real and verified** (see "What's confirmed
working," below). **But the actual reason this work started — that secrets
were already broadcast and durably logged — was never addressed for the data
that already existed before the cutover**, and the implementation's own
design doc asserts this data never existed, which is demonstrably false
against this repo's own history.

**Severity update, from directly inspecting the live SecureStore data
(read-only — copied the file to a scratch location to read around a
permissions issue, did not modify the original):** `athens-data/secure-store/athens.sqlite`
currently holds exactly **one** account (`admin@athens.local`, created
`2026-08-09T20:56:25Z` — the moment SecureStore itself was bootstrapped),
**zero** rows in `api_tokens`, and **zero** rows in `invites`. This means the
credential actually checked by the live system today is a freshly-generated
one, unconnected to whatever password/tokens existed in the old Fluree-era
flow — SecureStore did not carry any old credential forward. **The
historically-exposed password hash and any old token hashes are not usable
to authenticate against the current system.** This meaningfully lowers the
finding from "an attacker with that old ledger data can log in today" to:
the exposure is now a *forensic/reuse* risk, not a live authentication
bypass — still real (see below), just not the worst-case severity implied
before this check.

What still makes this worth acting on despite that:
- **Password reuse.** If the human operator set the same actual password for
  the new `admin@athens.local` bootstrap as they used before, the old
  exposed hash — even Argon2id, even if hard to crack — reveals real
  information an attacker could eventually use to reach the *current*
  password, since people reuse passwords across resets constantly. This
  isn't hypothetical without knowing the operator's actual behavior, so it
  can't be assumed away.
- **The historical ledger and the plaintext-adjacent export files are still
  sitting there, unaddressed, as a matter of hygiene** — independent of
  whether today's specific credential happens to be safe, leaving known
  -exposed secret material in a live, still-growing ledger (and in
  unencrypted export files in a working directory) is not a clean end
  state, and the port-8090 comment in `docker-compose.yml` itself
  acknowledges the port can still be opened for "bounded maintenance," at
  which point that data becomes directly queryable again.
- **This was never verified, only assumed.** D17's factual claim was wrong;
  even though the practical impact turned out to be lower than the wrong
  claim might have masked, the process gap (asserting instead of checking)
  is the same regardless of how this particular case landed.

### Evidence

- `SECURE_STORE_PLAN_V2.md`, decision D17: *"No import, live migration,
  ledger rewrite, credential rotation, or compatibility path. **No user or
  system has used this code outside testing.**"* This is stated as fact and
  used to justify skipping any remediation of pre-existing data.
- This repo's own `MODERNIZATION_LEARNINGS.md` (the "Identity was bolted
  on..." section, written earlier in the same work stream) directly
  contradicts that: it documents a real live cutover — "stopped the athens
  app container (quiesce writes), exported the live ledger... stood up a
  fresh empty ledger, loaded the transformed events... **a real HTTP login
  against the live instance returned the correct admin identity**" — plus
  multiple later entries describing live deployments and "live exploit smoke
  test" passes for the token/API work that followed.
- Checked the actual data on disk to see which claim is true:
  - `athens-data/fluree/` (the **currently live** ledger directory) has an
    unchanged `ledger` subdirectory mtime of **2026-08-06** — the exact date
    of that identity-migration cutover — and its `group` (consensus)
    subdirectory has an mtime of **today**, confirming it is still the same
    ledger, still actively being written to, not a fresh one stood up for
    SecureStore.
  - `athens-data/secure-store/athens.sqlite` was created **2026-08-09**,
    three days *after* that ledger was last reset. SecureStore was added
    alongside the existing ledger, not as a replacement for it.
  - `athens-data/fluree-migration-exports-20260806/` contains three EDN
    export files, still sitting unencrypted on disk, each matching
    `password-hash`/`invite-token`/`api-token/hash`.
- Concretely, this means the real admin account's actual `:user/password-hash`
  (from its `:user/complete-invite` event) and any `:api-token/create` events
  from the earlier PAT work in this same session are **still sitting in the
  live ledger's durable history right now**, exactly as exposed as they were
  before this fix — broadcast to every client that was connected at the time,
  logged forever in an event log that structural changes to the *schema*
  don't retroactively rewrite.
- `docker-compose.yml`'s own new comment on the Fluree port acknowledges the
  port can still be opened ("expose 8090 manually only for bounded
  maintenance") — when it is, this historical data is directly queryable
  again, unauthenticated, exactly as originally found.

### Why this matters

Both my own original plan (`SECURE_STORE_PLAN.md`) and the approved V2 plan
correctly treat "close the vulnerability going forward" and "remediate what's
already exposed" as two separate, both-necessary halves of the same problem.
V2's phase 5/6 gates only test the *going-forward* half ("Graph
snapshots/events contain no email, role, status, auth identity, password,
invite, or API-token field" — true for the *fresh schema*, not for the
*existing ledger's history*). D17 appears to have resolved the
already-exposed half by assuming the problem didn't exist, rather than by
checking. The approval checklist shows `[x] Approve decisions D1–D18` with no
indication D17 was checked against this repo's own written history before
sign-off.

### Recommendation

1. Confirm with the operator whether the current `admin@athens.local`
   password was reused from before 2026-08-09; if there's any chance it was,
   rotate it — this is now the one remaining concrete risk, not a broad
   "everything must be rotated" (there are no other accounts or tokens to
   worry about — see the severity update above).
2. Either run the ledger export/rewrite/replay this problem originally
   called for (the exact mechanism this repo already proved twice — Fluree
   1.x→2.0.3, and the identity migration itself), or, if a clean-slate reset
   is actually preferred, actually perform one (`npm run server:fluree:wipe`
   or equivalent) rather than leaving the pre-cutover ledger running
   unmodified next to the new SecureStore. Lower urgency now that no live
   credential depends on it, but still the right hygiene end-state.
3. Securely delete (not just leave in a working-tree `athens-data/` folder)
   the `fluree-migration-exports-20260806/*.edn` files, or move them
   somewhere access-controlled — they're a second, unencrypted at-rest copy
   of the same historical secret material.
4. Correct D17 in the plan doc, or add an addendum, so the written record
   matches what actually happened — future readers of `SECURE_STORE_PLAN_V2.md`
   shouldn't inherit the same wrong assumption, even though this particular
   instance turned out lower-severity than the wrong assumption implied.

## What's confirmed working (verified directly, not just read from the plan)

- **The actual broadcast fix is real.** Grepped `web/tokens.clj`,
  `web/admin.clj`, `web/auth.clj` for `broadcast!`/`process-event!`: zero
  hits. Account, token, and profile mutations genuinely no longer touch the
  WS broadcast path at all — this is the core structural fix, and it landed
  correctly.
- **The graph schema is now clean, not just trimmed.** `common_db.cljc`'s
  `v4-schema` and `v6-schema` are empty maps with explanatory comments
  ("Accounts have never shipped outside tests and now live exclusively in
  SQLite" / "API credentials live exclusively in SecureStore") — no
  `:user/*` or `:api-token/*` attribute remains in the graph schema at all.
  This goes further than my own plan (which kept `:user/uid`/`display-name`/
  `role` in Fluree as refs); the implementation went to fully scalar UIDs
  instead, which is a cleaner end state. **Confirmed exhaustively, not just
  spot-checked**: grepped every `:db.type/ref` attribute across the entire
  schema (`v1` through `v7`) — the only refs remaining are purely structural
  content refs (`:block/children`, `:block/refs`, `:block/property-of`,
  `:block/key`, `:event/time`, `:event/auth`, `:block/create`,
  `:block/edits`, `:asset/created`); none are account/identity refs, and
  `:asset/uploader` is explicitly a bare scalar (`{}`, no `:db/valueType`).
  Zero remaining graph user refs, confirmed at the schema level for the
  whole file, not just one attribute.
- **`presence.clj`'s full `:eavt` dump is unchanged — and that's fine now.**
  It still sends every datom in the database to every connecting client,
  unfiltered. Rather than filtering the dump (what I'd designed), the
  implementation made the *underlying store* structurally incapable of
  holding secrets, which makes the question moot going forward. This is a
  better fix than mine for new data — it doesn't rely on a filter staying
  correct as the schema evolves. It does not, and cannot, retroactively
  protect what's already in the ledger's history (see headline finding).
- **The docker-compose Fluree port fix landed.** `8090:8090` is no longer
  published by default, with a comment matching the metrics-port pattern
  already established in this file.
- **`SECRET_SURFACE.edn`/`secret_surface.clj` is real and currently green.**
  Ran the actual test suite: `athens.self-hosted.secret-surface-test`,
  `identity-surface-test`, and `web.auth-surface-test` together pass clean
  (6 tests, 30 assertions, 0 failures/errors) against the current codebase.
  The scanner's pattern is broader than what I'd proposed (also catches
  `role`/`status`/`email`/`oidc`/`auth`-shaped fields, not just
  `password`/`secret`/`token`/`hash`/`credential`), which is stricter and
  better defense-in-depth.
- **The invitation email path looks properly defended against header
  injection**, from what I checked: both sender and recipient addresses go
  through `jakarta.mail.internet.InternetAddress` with `.validate()`, the
  subject line is a hardcoded constant (never interpolated from user input),
  and the message body only interpolates server-generated values (the
  invite URL, an expiry timestamp) — I didn't find anywhere a raw
  display-name or attacker-controlled string reaches a header or gets
  concatenated into the subject.
- **SMTP retry classification is narrow and explicit**, per
  `MODERNIZATION_LEARNINGS.md`: only network exceptions and SMTP 4xx retry;
  auth failures and 5xx do not; programming exceptions are left to escape
  rather than being swallowed into a generic "retry" bucket. Sound design
  for the failure-mode discipline this plan called for.

## Note: scope grew substantially beyond what was asked or planned (informational — the goal was achieved, so not treated as a problem)

The implemented design (`SECURE_STORE_PLAN_V2.md`) is considerably larger
than either my own plan or the original request. Recorded here for the
record, not as a criticism — the core goal (close the credential-broadcast
vulnerability going forward, with a sound domain layer) was achieved, and
per direction that's what matters; scope growth on the way there is fine.

- **A full email-delivery subsystem was added** — SMTP configuration
  surface (`ATHENS_SMTP_*` env vars), Eclipse Angus Mail, and Resilience4j
  Retry — none of which was in the original ask ("plan out a meaningful user
  settings page...") or in my own SecureStore design. This is new runtime
  attack surface (SMTP credential handling, an outbound network dependency)
  and new operational burden (operators must now configure SMTP correctly
  or lose email invitations) introduced as a side effect of a security fix.
- **The migration engine was swapped.** My plan explicitly recommended
  reusing `athens.common.migrations` — already generic/storage-agnostic and
  already proven for the Fluree ledger — specifically to avoid a new
  dependency. The implementation instead adopted Flyway, a new dependency
  with its own idiom this codebase didn't otherwise use. The result (D4,
  "the existing Athens migration helper is not reused") may well be a
  reasonable call on its own merits (Flyway's checksum validation is a real
  property `common.migrations` doesn't have), but it's a deviation from an
  explicit recommendation, not something flagged as a deviation anywhere I
  found.
- **HugSQL was added on top of `next.jdbc`** — another dependency/idiom not
  previously in this codebase, not called for in either plan.
- None of this is necessarily wrong, but a security-fix task quietly
  growing into "also add transactional email delivery with a new retry
  library" is the kind of scope expansion worth a human explicitly signing
  off on per line-item, not just approving as one 18-decision bundled
  checklist (D1–D18) where the highest-risk-of-error item (D17) turned out
  to be factually wrong.

## Items closed out (previously flagged as unverified, now checked directly)

- **SQL injection safety and ownership-scoping: audited fully, confirmed
  sound.** Read the complete HugSQL resource file
  (`resources/athens/self_hosted/secure_store.sql`, all 30 queries) and the
  full transaction-composition layer in `secure_store.clj`. Every query uses
  named-parameter binding (`:user_uid` etc.) — no string-built SQL anywhere,
  no injection surface. Every ownership-scoped mutation includes the
  relevant uid directly in its `WHERE` clause, not a check-then-act pattern:
  `revoke-own-api-token!` is `WHERE token_uid = :token_uid AND user_uid =
  :user_uid`; `own-api-tokens`/`revoke-account-tokens!` are scoped by
  `user_uid`. The one-time-invite-claim race safety is correctly
  implemented as a conditional `UPDATE invites SET consumed_at = :now WHERE
  ... consumed_at IS NULL ... RETURNING *` — SQLite's single-writer model
  makes this genuinely atomic, so only one concurrent claimant can ever
  succeed. `update-role!`/`revoke-account!` both call `require-admin!` and
  the last-active-admin check *inside* the same `jdbc/with-transaction`
  before mutating, and `revoke-account!` correctly cascades to
  `revoke-account-tokens!` in that same transaction (an account can't be
  revoked while leaving its tokens live). This is a well-built domain layer.
- **`athens-data/secure-store/` being owned by `root`: not a SecureStore
  -specific issue.** Checked the Dockerfile, `docker-compose.yml`, and every
  Helm template: there is no `USER` directive, no `securityContext`, no
  `user:` override anywhere in this repo. The whole app has always run as
  root in its containerized form, for every feature, not something this
  work introduced or regressed. Worth a general non-root hardening pass
  someday, but out of scope for this review and not a SecureStore finding.
- **`.codex/config.toml`: confirmed unrelated.** `git diff` shows a two-line
  addition setting `approval_mode = "approve"` for the `clojars-deps` MCP
  tool's `get_clojars_latest_version` — local dev-tooling config, nothing to
  do with SecureStore.
