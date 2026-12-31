# Code layout

A new reader should find a behaviour from the folder names alone, and find it
defined once. Today one feature is spread over several folders by file type,
and a few files own most of the application.

## Rules

1. **A folder is a feature.** Its events, subscriptions and views are in it, and
   its React components are in the folder of the same name under
   `src/js/components`.
2. **Dependencies go one way:** `app` uses `features`, `features` use `lib`.
   Two features never need each other both ways, and `lib` needs only `lib`.
3. **A feature has one front door.** Other code requires `core.cljs` of a
   feature, never the files behind it.
4. **An event's name says who owns it.** `:sidebar/close` is registered in
   `features/sidebar` and nowhere else.
5. **Split a large feature by what it does, not by file type.** `events.cljs`
   and `views.cljs` suit a small feature. In a large one they become two new
   files that hold everything.

Rule 5 comes from this repository: `events.cljs` and `features/editor/impl/keydown.cljs`
have more than a thousand lines each.

`npm run -s lint:bricks` enforces rules 2 and 3, and `npm run -s lint:re-frame-names`
rule 4: each event, effect, coeffect and subscription is registered in one place.
A name after a brick (`:athens.features.x/y`, or `::name` in the brick) is
registered in that brick, and only the brick names it. A plain name that a brick
registers and other code uses is in the docstring of the brick's `core`.

The tables give each folder and what belongs in it. A row marked *in place*
exists. For the others, the last column says where that code is.

## Browser, `src/cljs/athens`

| Folder | Holds | Where it is now |
|---|---|---|
| `app/` | start, routes, page frame, toolbar | `core`, `router`, `views.cljs`, the start of `events.cljs`, `listeners.cljs` (what the shortcuts that work everywhere do); what back does while something covers the page is in `src/js/components/utils/overlayHistory.ts`, and that it does so only below `md` in `hooks/useBackCloses.tsx` |
| `features/page_history/` | a page as it was after each change, playing the changes, bringing one back | in place |
| `features/kept_edits/` | edits on the device until the server has answered | in place |
| `features/sync/` | the live connection with the server: connecting and reconnecting, edits until they are answered, what comes from the server, and whether it is safe to leave; who hears the rest of what the server says is named with `on-message!` and `on-change!` | in place |
| `features/right_sidebar/` | the pages, blocks and graphs that are kept open beside the page | in place |
| `features/left_sidebar/` | left sidebar, whether each sidebar is open on each layout | `views/left_sidebar`, part of `useLayoutState.tsx` |
| `features/copy_text/` | blocks written as text to copy | in place |
| `features/outline/` | blocks in their tree, selection, drag, the moves of blocks, the block menu (a feature adds its entries with `add-menu-items!`), and when the editor of a plain block saves and takes a change. The page of one block is in `features/pages` | in place |
| `features/block_types/` | how each type of block is drawn: each way registers itself, with the switch that can turn it off | in place |
| `features/reactions/` | the emoji on a block or comment | in place |
| `features/editor/` | the field that is typed in and what each key does there, the "/" menu (a feature adds its entries with `add-command!`), autocomplete, paste, and the edits that move a block | in place |
| `features/help/` | the help: syntax and keyboard shortcuts | in place |
| `features/themes/` | how Athens looks: the themes that come with it, those people add, and the choice between them | in place |
| `features/install/` | Athens as an app: installing it, and the page that shows when its server cannot be reached (`resources/public/service-worker.js`) | in place |
| `features/shortcuts/` | the one list of keyboard shortcuts, and which one a key press is | in place |
| `features/search/` | finding or making a page | `views/athena.cljs` |
| `features/bottom_bar/` | the bar at the bottom of a narrow or touch screen: navigation, or the keys an on-screen keyboard does not have | in place |
| `features/ask/` | questions about the notes that a language model answers: what counts as one, its answer, looking further | in place |
| `features/dictation/` | speaking a text into a block: the microphone, the bar that shows it, where the text goes | in place |
| `features/link_offers/` | links to the pages that a new text mentions, and to new ones: the card that offers them, and putting them in | in place |
| `features/rewriting/` | Clean up and Summarize: a language model writes the text of a block again | in place |
| `features/pages/` | the page of a title and of a block, the daily notes and the day that they start at, all pages, the map, and making, renaming, merging and deleting pages | in place |
| `features/comments/` | conversations about a block: their threads, the boxes to write in, the mark on a block, the margin beside the page | in place |
| `features/notifications/` | inbox, delivery, toasts | in place |
| `features/types/` | the types that people make: their properties, typed blocks, what their pages and menus show | in place |
| `features/queries/` | queries: blocks that list what meets their conditions, as a table, a board or a list, and their pins in the menu | in place, the pinned section in `views/left_sidebar` |
| `features/session/` | what the server said about who is here: the account, the services of this Athens, the parts that are on | in place |
| `features/login/` | asking who is signed in, the login page, the first account, an invite, your card in Settings, logging out | in place |
| `features/members/` | the accounts and invites that an admin sees in Settings | in place |
| `features/my_tokens/` | your API tokens in Settings | in place |
| `features/server_settings/` | the switches for the parts of Athens and its status, in Settings | in place |
| `features/graph/` | reading the graph in the browser | in place |
| `features/graphs/` | the graphs that someone is in: making one, its name, its people and agents, going from one to another, and what an admin sees | in place |
| `features/people/` | people and their names: who is signed in, everyone, the page of a person and the link to it | in place |
| `lib/` | what several features use, each a library of its own: dates, undo, going from field to field in a sentence (`stepper`), one piece of work at a time for an id (`in_flight`), the answer for an error (`problem`), `text`, `saving` (whether what someone changed is saved), `settings_card` (the shape of a card in Settings), `links` (how a link is written), `embeds` (the uid of a block inside an embed), `editor_elements` (the textareas that edit blocks and pages), `text_field` (a textarea that grows with its text, and what is typed and selected in it), `mentions`, `logging`, `graph_address` (which graph an address is of) (all in place), parser, graph access, screen size and pointer | `screen`, `parser`, `db`, `self_hosted`, `util` |

## Shared and server

| Folder | Holds | Where it is now |
|---|---|---|
| `src/cljc/athens/graph/` | reading and changing the graph | `common_db.cljc` and `common_events/` |
| `src/cljc/athens/features/properties/` | working out a change to the properties of a block or page; it needs the graph operations, so it is not in `lib`, and nothing of the browser | in place |
| `src/clj/athens/self_hosted/` | the server; `op_log`, `components/graphs` (every graph is opened there, the first one too) and `web` say what they own | in place |
| `mcp/` | the MCP server for AI agents, a program of its own that uses the API | in place |
| `src/clj/athens/features/meaning/` | finding blocks by what they mean, with a service that runs a model | in place |
| `src/clj/athens/features/page_finder/` | finding the pages that a text mentions, by their names and by what the text means, and telling which names could be new pages | in place |
| `src/clj/athens/features/accounts/` | a library: the accounts of the people who can sign in | in place |
| `src/clj/athens/features/ask/` | a library: looking up what fits a question, and an answer from that by a language model | in place |
| `src/clj/athens/features/api_tokens/` | a library: the tokens with which a program acts for an account | in place |
| `src/clj/athens/features/graph_access/` | a library: which graphs there are, who is in them, and what agents may do there | in place |
| `src/clj/athens/features/provider_groups/` | a library: the groups that a single sign-on provider or a directory puts people in, for as long as they count | in place |
| `src/clj/athens/features/provisioning/` | a library: letting a directory say who has an account and what groups there are, with SCIM or when Athens reads it | in place |
| `src/clj/athens/features/membership/` | a library: the first account, invites, and taking an account away | in place |
| `src/clj/athens/features/instance_settings/` | a library: which parts of Athens are switched on | in place |
| `src/clj/athens/features/sign_in/` | a library: who is asking, with sessions, tokens, passwords and the setup token | in place |
| `src/clj/athens/features/single_sign_on/` | a library: signing in, accepting an invite and connecting an account with an OIDC provider | in place |
| `src/clj/athens/lib/sqlite/` | a library: running statements on a SQLite file and refusing conflicts | in place |
| `src/clj/athens/lib/ai_service/` | a library: asking a service that runs a model | in place |
| `src/clj/athens/lib/language_model/` | a library: letting a language model work on a text, or answer with tools | in place |
| `src/clj/athens/lib/mcp_client/` | a library: using the tools of an MCP server | in place |
| `src/clj/athens/lib/encryption/` | a library: encrypting bytes before they are on a disk | in place |
| `src/clj/athens/lib/photo/` | a library: a small upright copy of a photo, without its metadata | in place |
| `src/clj/athens/lib/ldap/` | a library: reading the people and groups of an LDAP directory | in place |
| `src/clj/athens/lib/oidc/` | a library: asking a single sign-on provider who signed in and what a token allows | in place |
| `src/clj/athens/lib/scim/` | a library: answering a directory that keeps people and groups up to date with SCIM | in place |
| `src/clj/athens/lib/secrets/` | a library: passwords, tokens and comparing secrets | in place |
| `docs/adr/` | decision records | here and in `doc/adr/` |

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

- `views/comments` (now `features/comments`) and `js/components/Comments` change together in 56% of the
  commits that touch the less often changed of the two; `types` and
  `js/components/Query` in 47% (last 400 commits, small samples: 9 and 7).
- Some areas need each other both ways, such as `events` with `subs`.

**Not adopted: Polylith.** It is made for building several programs from shared
parts. Athens is one server and one browser client.

**Limit.** Folders make an owner visible; they do not make code right. The
sidebar bugs came from a missing "close" and from a component keeping old
values. Rules 3 and 4 would have shown the first, and only a test showed the
second.
