# Touch paths for keyboard actions

Principle P7 in `MOBILE_EXPERIENCE_PLAN.md`: every keyboard-only action has a
touch path. One row per action, naming the e2e test that performs it by touch.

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
