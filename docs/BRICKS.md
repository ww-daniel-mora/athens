# Bricks: plan and status

Athens becomes a set of small libraries. Each has one front door, a hidden
implementation, and a contract test that says in short sentences what it
promises. The layout and the reasons are in `docs/CODE_LAYOUT.md`.

## How one brick is made

1. An implementer (Haiku for a library that needs nothing, Sonnet for the rest)
   follows the skill `athens-brick` on a branch of its own.
2. A reviewer (Sonnet) who has not seen the work follows
   `athens-review/references/review-a-brick.md`. Findings go back to the
   implementer until the review is clean.
3. The orchestrator reviews last, merges, and runs the browser tests.
4. Each miss, by whoever made it, changes a check first, or the instructions if
   no check can find it. It is written in the "Learned" table of that skill.

A brick is done when all four have happened. Two misses of one kind mean that
the instruction does not work: replace it, do not repeat it louder.

## Order

Libraries that need nothing come first, because the rest is built on them. A
namespace that a mobile ticket is changing waits until that ticket is merged.

| Wave | Bricks | From | Waits for |
|---|---|---|---|
| 0 | `features/right_sidebar` | `views/right_sidebar` | |
| 1 | `lib/dates`, `lib/undo`, `features/notifications` | `dates`; `undo`; `notifications`, `views/notifications` | |
| 2 | `lib/logging`, `lib/patterns`, `lib/in_flight`, `lib/stepper`, `lib/problem`, `features/help` | `common/logging`, `patterns`, `utils/in_flight`, `madlibs`, `web/api_v1/problem`, `views/help` | wave 1 reviewed: its lessons come first |
| 3 | `lib/parser`, `lib/telemetry`, `features/presence`, `features/queries` | `parser`, `telemetry`, `self_hosted/presence`, `types/query` | wave 2 |
| 4 | `lib/graph`, `lib/events` | `common_db`, `db`, `reactive`; `common_events` | operation log branch |
| 5 | `features/comments`, `left_sidebar`, `types`, `account`, `outline`, `editor`, `pages` | see `docs/CODE_LAYOUT.md` | mobile tickets, wave 4 |
| 6 | `lib/sync`, and the server: `op_log`, `secure_store`, `accounts`, `assets`, `api` | `events/remote`, `self_hosted` | operation log branch |

Wave 4 is the largest gain. `common_db` has 200 public definitions and 41 users,
and `db` repeats parts of it.

## Status

| Brick | Made | Reviewed | Final review | Findings |
|---|---|---|---|---|
| `features/right_sidebar` | yes | yes | yes | 1 block, 8 should fix; all fixed. Found an old bug: a deleted page stayed in the list |
| `lib/dates` | yes | yes | yes | 3 block, 9 should fix; all fixed. Found an old bug: a page named "February 30" renamed the page of February 28 |
| `lib/undo` | yes | yes | yes | 7 block, 3 should fix, then 1 in the final review; all fixed |
| `features/notifications` | yes | yes | yes | 3 block, 6 should fix; all fixed. Found an old bug: unread was counted in three ways |
