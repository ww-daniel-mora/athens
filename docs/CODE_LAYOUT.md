# Code layout (proposal)

Status: proposed, 2026-12-25. Nothing has been moved yet.

A new reader should find a behaviour from the folder names alone, and find it
defined once. Today one feature is spread over several folders by file type,
and a few files own most of the application.

## Rules

1. **A folder is a feature.** Its events, subscriptions and views are in it, and
   its React components are in the folder of the same name under
   `src/js/components`.
2. **Dependencies go one way:** `app` uses `features`, `features` use `common`.
   A feature does not reach into another one.
3. **A feature has one front door.** Other code requires `core.cljs` of a
   feature, never the files behind it.
4. **An event's name says who owns it.** `:sidebar/close` is registered in
   `features/sidebar` and nowhere else.
5. **Split a large feature by what it does, not by file type.** `events.cljs`
   and `views.cljs` suit a small feature. In a large one they become two new
   files that hold everything.

Rule 5 comes from this repository: `events.cljs` has 1,632 lines and
`textarea_keydown.cljs` 1,128.

A check enforces rules 2, 3 and 4, or they will not last. clj-kondo, which we
already run, covers 2 and 3 with its own `:discouraged-namespace` setting per
group of namespaces; the check for event names is extended for 4.

## Browser, `src/cljs/athens`

| Folder | Holds | Comes from |
|---|---|---|
| `app/` | start, routes, page frame, toolbar | `core`, `router`, `views.cljs`, the start of `events.cljs` |
| `features/sidebar/` | left and right sidebar, whether each is open on each layout | `views/left_sidebar`, `views/right_sidebar`, part of `useLayoutState.tsx` |
| `features/outline/` | blocks, selection, drag, block menu | `views/blocks`, part of `events.cljs` |
| `features/editor/` | what each key does, autocomplete, paste | `textarea_keydown.cljs`, `editor.cljs`, the enter, indent and backspace events |
| `features/pages/` | node page, daily notes, all pages, graph view | `views/pages`, part of `events.cljs` |
| `features/comments/` | threads, composer, rail | `views/comments` |
| `features/notifications/` | inbox, delivery, toasts | `notifications`, `views/notifications` |
| `features/types/`, `features/queries/` | user types and properties; query blocks | `types` |
| `features/account/` | login, invites, tokens, settings | `events/auth.cljs`, `views/pages/auth.cljs`, `settings.cljs` |
| `common/` | what several features use: graph access, sync, parser, dates | `db`, `reactive`, `self_hosted`, `events/remote.cljs`, `util` |

## Shared and server

| Folder | Change |
|---|---|
| `src/cljc/athens/graph/` | one home for reading and changing the graph: `common_db.cljc` and `common_events/` |
| `src/clj/athens/self_hosted/` | stays; `op_log`, `secure_store` and `web` already say what they own |
| `docs/adr/` | takes the records in `doc/adr` under their own numbers, so there is one folder |

## Order

1. Untangle the pairs that need each other (below). Moving them first would
   only move the tangle.
2. Move one feature per commit, with no change in behaviour in that commit:
   `sidebar`, `notifications`, `comments`, `queries`, `types`, `account`,
   `editor`, `outline`, `pages`, then `common` and `graph`.
3. Turn the check on for each feature as it is moved.

It starts after the open mobile tickets are merged, because each move would
conflict with them.

## What this is based on

Read on 2026-12-25.

- **re-frame** gives one folder per panel, each with its own `db`, `subs`,
  `views` and `events`, as the structure for larger apps, and event names that
  carry their context
  ([App structure](https://github.com/day8/re-frame/blob/master/docs/App-Structure.md)).
- **Status mobile**, the closest large app (ClojureScript, re-frame), keeps 888
  of the 1,123 files in `status_im` under `contexts/<feature>`. Its
  subscriptions are still in one central folder
  ([source](https://github.com/status-im/status-mobile/tree/develop/src/status_im)).
- **Metabase** has 154 folders under `src/metabase`, a list of which module may
  use which, one or a few public namespaces for each, and a check on both
  ([module rules](https://github.com/metabase/metabase/blob/master/.clj-kondo/config/modules/config.edn)).
- **Bulletproof React** uses the same `app`, `features` and shared split, with
  imports in one direction and none between features
  ([Project structure](https://github.com/alan2207/bulletproof-react/blob/master/docs/project-structure.md)).
- **Against it:** Logseq and Penpot, both large and both ClojureScript, split by
  file type first (`components` and `handler`; `ui` and `data`). Feature
  folders are a choice, not the only one that works. No controlled comparison
  of the two turned up.

Measured here:

- `views/comments` and `js/components/Comments` change together in 56% of the
  commits that touch the less often changed of the two; `types` and
  `js/components/Query` in 47% (last 400 commits, small samples: 9 and 7).
- Nine pairs of areas need each other both ways: `events` with `subs`,
  `views.blocks`, `views.comments` and `views.notifications`; `views.blocks`
  with `views.comments`, `views.pages` and `types.default`; `types.user-types`
  with `types.dispatcher` and `types.query`.

**Not adopted: Polylith.** It is made for building several programs from shared
parts. Athens is one server and one browser client.

**Limit.** Folders make an owner visible; they do not make code right. The
sidebar bugs came from a missing "close" and from a component keeping old
values. Rules 3 and 4 would have shown the first, and only a test showed the
second.
