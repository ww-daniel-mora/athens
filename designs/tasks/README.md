# Tasks redesign

`tasks.pen` is the review source. It defines the new task grammar in three
canvases: inline creation, saved/editing, and density variants for references,
sidebar, query table, and board.

The historical HTML mockup under `history/` is preserved verbatim as input. It
is not the current specification: it omitted Priority, relied on tiny helper
text, and treated creation as a forced step sequence. The new direction keeps
the fast title path while exposing optional metadata in one compact rail.

The reviewed grammar is implemented by the controlled `TaskSurface` TSX
component and CLJS adapters for inline, reference, sidebar, query-table, and
board densities. Its state matrix is executable in Ladle.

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
