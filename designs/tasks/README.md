# Tasks redesign

`tasks.pen` is the review source. It defines the native task-row grammar in
three canvases: title-led creation/editing, saved rows with ordinary child
notes, and density variants for references, sidebar, query table, and board.

The historical HTML mockup under `history/` is preserved verbatim as input. It
is not the current specification: it omitted Priority, relied on tiny helper
text, and treated creation as a forced step sequence. The new direction keeps
the fast title path while exposing optional metadata in one compact rail.

The task row is the primary editing surface. A saved task has a status control
and title on its first line, then a compact metadata rail containing only saved
values. `To Do` and the current user are established during the atomic task
conversion. Optional tags, due date, and priority remain absent until set.

Editing the title enters the keyboard path: Title → Assignee → Tags → Due date
→ Priority. Shift+Tab reverses it. Only the active optional field becomes an
inline control; committed values return to compact metadata. There is no
Details button, pencil action, generic property popover, or persistent shortcut
copy in the application row.

Task notes are ordinary child blocks under the task. They use the normal Athens
parser, editor, indentation, references, and block commands; the redesign does
not create or edit `:task/description`. Existing legacy description properties
are left untouched and hidden.

The reviewed grammar is implemented by the controlled `TaskSurface` TSX
component and thin CLJS adapters for inline, reference, sidebar, query-table,
and board densities. Its state matrix is executable in Storybook.

The status control keeps a compact 16px visual square inside a 24px pointer and
keyboard target. The shared surface centers that target against the task's
title line; adapters must not add per-surface vertical offsets. Creation keeps
Tab, Enter, and Escape as keyboard accelerators without displaying a persistent
shortcut sentence below every task being created.

Agentation is mounted from a Shadow development preload and is deliberately
opt-in so its interaction-blocking review mode cannot change ordinary
development or e2e behavior. Because the preload is outside the application
dependency graph, release builds omit the tool and its dependencies entirely.
Open the app with `?agentation=1`, or set
`localStorage['athens.agentation.enabled'] = 'true'` for persistent review
sessions.

`pen status` and local JSON validation work, but PNG export requires a Pencil
CLI account/key. No credential is stored in the repository; authenticate the
CLI and run `pen export designs/tasks/tasks.pen` when a reviewed raster export
is needed. The source artifact remains the versioned decision record.
