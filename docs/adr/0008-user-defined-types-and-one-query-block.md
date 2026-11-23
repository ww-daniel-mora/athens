# User-defined types and one query block replace the Task special case

**Status:** implemented (2026-11-22). Deviations from the text below, all
small:

- Dates are stored as ISO strings (`2026-11-22`), as the old due-date
  picker already did, not as daily-page refs.
- The seeded Task type has Status, Assignee, Due and Priority. "Page" was
  left out: a block's page is where it lives, so storing it again would
  only drift. Status is a slot but skipped by the tab-through.
- `/todo` stays, as plain `{{[[TODO]]}}` markup - no code refers to Task.
- `GET /api/v1/tasks` became `GET /api/v1/types/{name}/blocks`.
- Cmd+Enter on a typed block toggles its checkbox.
- Conditions sit on their own line under the config sentence rather than
  inside it, so the sentence's Tab order stays fixed.
- The Pencil design step was skipped at the user's request.

Tasks are the only structured data in Athens that the app understands, and
the app understands them by name. `[[athens/task]]` is checked directly in
`db.cljs` (Enter/Backspace/navigation), `views/blocks/core.cljs`,
`views/left_sidebar/tasks.cljs` and the assigned-task notification. A task's
title lives in a separate `:task/title` child property, not in the block's
own text. Two query block types also ship side by side:

- `/query` (`athens.types.query.*`), whose `SCHEMA` and `GROUP_BY_OPTIONS`
  are hardcoded to `:task/*` keys.
- `/board` (`athens.types.board.*`), which reads entity types and columns
  from whatever the graph contains.

The roadmap left the choice between them open (`BETA_COMPLETION_ROADMAP.md`,
"Queries").

That makes Task a special case. Nothing a user builds can get the same
treatment. This ADR replaces it with a general mechanism, and Task becomes
the first ordinary user of that mechanism.

The building blocks already exist. Properties on any block
([doc/adr/0026](../../doc/adr/0026-properties.md)), property keys as pages,
`:property/enum` on a property's page, `:entity/type` as a plain property,
and `/board`'s data-driven columns already cover most of what is needed. What
is missing is a way for users to define a type, property kinds, and a query
block that is not tied to Task.

## Types are pages you opt in to

A **type** is a page explicitly marked as a type, whose type-properties
property lists the property keys that make it up. Nothing becomes a type
implicitly. In particular, `#tag` does not create types (the Tana and Logseq
database-version approach): in Athens `#tag` is already a page reference, and
every existing tag would retroactively look like a type.

There are two ways to create a type, and both produce the same page:

- **"Make a type from these properties"** in a block's menu creates the type
  page, pre-filled with that block's property keys. The block becomes the
  first instance of the type.
- **"Make this page a type"** on any page.

Every type registers `/<Name>` in a separate "Your types" section of the
slash menu. This is the extensibility point: any set of properties *can* be
made into a slash command, but only on request. Unmarking the page removes
the command.

## The schema is live, not copied

A typed block stores only `:entity/type [[Type]]` plus the values actually
filled in. Its property slots are worked out from the type page each time it
renders. Adding a property to a type shows an empty slot on every existing
instance, with no migration. Removing one leaves existing values in place as
ordinary properties.

This is Tana's supertag behavior. The other model was Anytype's, where
templates copy properties onto objects. Its users report having to keep
types and templates in sync by hand, which is the failure this avoids.
`;;` templates stay as they are: templates copy *content*, types define
*shape*.

## One type per block, for now

`:entity/type` stays single-valued in the first version. Multiple types per
block (Tana and Logseq allow this) means deciding what happens when two types
claim the same property. That is deferred, but nothing in this design should
make single-valued `:entity/type` hard to lift later.

## A typed block's title is its own text

The block's string is the title. `:task/title`, and the title special-casing
it forced on `db.cljs`, are removed. Any block can be given a type without
restructuring it.

## Property kinds

A property's kind is stored on its property page, next to `:property/enum`,
so it applies to every type that uses the property. First set:

| Kind | Editor | Query conditions |
|---|---|---|
| Text (default) | the block's own text | contains / is empty |
| Choice | enum picker, values editable in place | is / is not; can be a board column |
| Date | date picker | before / after / within next N days |
| Person | user picker; **notifies the picked person** | is me / is a given person |
| Page | page-search picker | links to a page |
| Number | number field | = / < / >; sortable |

Task needs exactly these, so it can be rebuilt with nothing special left
over:

- Assignee is a Person property, so the assignment notification becomes a
  behavior of the Person kind, available to any type.
- Due date is a Date property.
- Status and priority are Choice properties.
- The checkbox comes from marking one Choice value as the "complete" value.

Multi-value properties, a separate checkbox kind, and formulas are out of
scope.

## Creation flow: tab-through for every type

Running a type's slash command, for example `/Book`, puts the block into that
type with the cursor in the title. From there:

- **Tab** moves through the property slots, each using its kind's editor.
- **Enter** finishes at any point.
- **Esc** leaves the remaining slots empty.

This is `/task`'s existing tab-through (`TaskCreationField.tsx` and its e2e
coverage) made generic, so that hardening carries over. A type page can
optionally limit which properties the flow visits; the default is all of
them.

## One query block

`/board` becomes the query block, and `/query` (`athens.types.query.*`) is
deleted. The query is described by the existing fill-in-the-blanks sentence
(`Madlibs/Sentence`), extended with conditions:

> Show **Tasks** where **Assignee** is **me** and **Due** is **within 7
> days**, as a **board** grouped by **Status**

Each condition's pickers depend on the property's kind. The first version
supports "and" only; "or" can come later as a second clause. Two
alternatives were rejected:

- **Notion-style filter rows**: a form builder, heavier than anything else
  in Athens.
- **A text query language**: hard to discover, and it needs a parser and
  error messages.

## Pinned queries replace the sidebar task list

Any query block can be **pinned to the sidebar**. The sidebar section refers
to the block and shows its results as a compact list, with a result count
and an empty state such as "All caught up". New graphs come with one pinned
query, "My tasks" (Task where Assignee is me and Status is not complete).
That is ordinary content, editable and deletable. The hardcoded
`left_sidebar/tasks.cljs` list is removed.

## Task is starter content

New graphs get a seeded `Task` type page, its property pages with kinds and
choice values, and the pinned "My tasks" query. All of these are ordinary,
editable and deletable. No code refers to Task by name.

## No migration

Existing tasks on the live graph are test data. No conversion is written.
Old-model tasks remain in the graph as blocks with unrecognized properties,
and all `[[athens/task]]` / `:task/*` code is deleted (no compatibility
path).

## Consequences

- `athens.types.query.*` (~1,200 lines) is deleted. Most of
  `athens.types.tasks.*` and the `[[athens/task]]` checks in `db.cljs`,
  `views/blocks/core.cljs`, the left sidebar and notifications are deleted or
  generalized.
- `athens.types.board.*` becomes the query block, and its "list" layout stub
  must be built or dropped.
- New concepts to build: type pages, property kinds, kind-aware editors and
  conditions, the generic tab-through, and pinned queries.
- The `/query`-vs-`/board` question in `BETA_COMPLETION_ROADMAP.md` is
  settled: `/board` wins, under the name "query".

Expected build order:

1. merge the query blocks
2. property kinds
3. type pages and slash commands
4. generic tab-through
5. pinned queries
6. rebuild Task on all of the above and delete the old Task code.

UI for the type page, the query sentence with conditions, the pinned sidebar
section and the "Your types" slash section is designed in Pencil
(`athens-ui-design-loop`) before implementation planning.
