# Avatars & Gravatar — Plan C (USER_SETTINGS_PLAN_V3.md Sections 3 [avatar/Gravatar slice] + 4)

**Status:** Design split from `USER_SETTINGS_PLAN_V3.md`; **scope not yet
confirmed** — flagged in pressure-testing as disproportionately large
relative to the project's original motivation (server-wide settings split +
invite management). Revisit scope before treating this as approved.

## Scope as currently written in V3

Full image-processing pipeline: server-side JPEG/PNG decode, EXIF
orientation correction, circular interactive crop UI validated and
performed server-side, four eager derivative sizes (64/128/256/512px),
transparency-aware format selection (PNG vs JPEG), immutable
content-addressed storage (`avatars/{user-uid}/{upload-id}/...`, isolated
from graph attachments' `graph/{sha256}`), a durable cleanup worker with
exponential-backoff retries for both disk and S3 backends, and
authenticated derivative serving. Plus Gravatar: mode enum
(`none|account_email|custom_email`), server-side proxying (Athens fetches
and re-serves so browsers never contact Gravatar or see the email hash),
retry policy for transient failures, 24-hour conditional refresh.

## Open question to resolve before planning implementation

Is this full pipeline actually wanted now, or would a simpler first cut
serve the same user-facing need — e.g. a single fixed-size server-side
resize with no interactive crop UI, no multi-derivative eager generation,
no dedicated cleanup worker? Comparable self-hosted apps typically ship
something much smaller for "let a user upload a profile picture." The
richer version may be the right call if avatar quality/crop control
matters a lot here — worth an explicit decision, not a default, given the
scope gap.

## Dependencies

- Needs Plan B's profile-transaction pattern established (partial-update
  domain function, directory-safety discipline) as a foundation — soft
  dependency, not a hard blocker, but landing after Plan B avoids building
  the transaction pattern twice.
- Gravatar mode `account_email` reuses the account's own login email for
  the hash — an explicit user opt-in (not a forced default), consistent
  with the earlier-established position that forcing login-email reuse for
  Gravatar lookup would be an unwanted coupling; opt-in is fine.

## Verification (once scoped)

Image tests: JPEG/PNG, EXIF rotation, transparency, crop validation, all
declared limits/errors, derivative dimensions, recrop, replacement/removal,
disk/S3 deletion, abandoned-upload recovery, Gravatar 200/404/429/5xx
flows. Directory-privacy test confirming no email/hash ever leaks.
