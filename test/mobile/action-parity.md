# Touch paths for keyboard actions

The touch path of each keyboard-only action, or `none` and why. One row per action, naming the e2e test that performs it by touch.

| Action | Keyboard | Touch path | Test |
|---|---|---|---|
| Indent | Tab | Editing bar, Indent | `editing-bar.spec.ts`: "indent, outdent, undo and redo keep the editor and its caret" |
| Outdent | Shift+Tab | Editing bar, Outdent | same |
| Undo | Ctrl/Cmd+Z | Editing bar, Undo | same |
| Redo | Ctrl/Cmd+Shift+Z | Editing bar, Redo | same |
| Link a page | `[[` | Editing bar, `[[` | `editing-bar.spec.ts`: "[[, / and hide keyboard work as typing does" |
| Block commands | `/` | Editing bar, `/` | same |
| Stop editing | Escape | Editing bar, Hide keyboard | same |
| Search | Ctrl/Cmd+K | Navigation bar, Search | `navigation-bar.spec.ts`: "today, search, notifications and menu do their jobs" |
| Show the left sidebar | Ctrl/Cmd+\ | Navigation bar, Menu | same |
| Delete a query block | Backspace on its empty first field | Block menu, Delete query | `queries.spec.ts`: "Backspace deletes each field character by character, defaults included, then deletes the block" |
| Select several blocks | Shift+Up, Shift+Down | none: by touch, blocks are chosen one at a time | |
