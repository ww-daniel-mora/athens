# Touch paths for keyboard actions

The touch path of each keyboard-only action, or `none` and why. One row per action. The last column names the browser test that does it by touch; it is empty where there is none.

| Action | Keyboard | Touch path | Test |
|---|---|---|---|
| Indent | Tab | Editing bar, Indent | `editing-bar.spec.ts`: "indent, outdent, undo and redo keep the editor and its caret" |
| Outdent | Shift+Tab | Editing bar, Outdent | same |
| Undo | Ctrl/Cmd+Z | Editing bar, Undo | same |
| Redo | Ctrl/Cmd+Shift+Z | Editing bar, Redo | same |
| Link a page | `[[` | Editing bar, `[[` | `editing-bar.spec.ts`: "[[, / and hide keyboard work as typing does"; `inline-menus.spec.ts`: "links a page" |
| Block commands | `/` | Editing bar, `/` | same; `inline-menus.spec.ts`: "filters the commands, and Enter takes the first" |
| Dictate | Alt+M | Navigation bar, Dictate; Editing bar, Dictate; from `md` up the toolbar, Dictate | `dictation.spec.ts`: "the microphone in the editing bar dictates, and the keyboard stays" |
| Finish dictating | Alt+M | The same button, or the dictation bar, Done | same |
| Give up a dictation | Escape outside a block | Dictation bar, Cancel | `dictation.spec.ts`: "a recording that failed is sent again, and can be dropped" |
| Link the pages that a dictation mentions | Tab to the card, Space, Enter | tap the pages and then Link | `link-offers.spec.ts`: "picked words become links that read as they were said, and Undo takes them back" |
| Stop editing | Escape | Editing bar, Hide keyboard | same |
| Search | Ctrl/Cmd+K | Navigation bar, Search; from `md` up the menu, Search | `navigation-bar.spec.ts`: "today, search, notifications and menu do their jobs" |
| Show the menu | Ctrl/Cmd+\ | Navigation bar, the name of the graph; from `md` up the toolbar, Show navigation | same |
| Turn a block into a checkbox | Ctrl/Cmd+Enter | `/`, Todo | |
| Bold, italic, strikethrough, underline, highlight | Ctrl/Cmd+B, I, Y, U, H | type the marks, such as `**` | |
| Break a line inside a block | Shift+Enter | none: an on-screen keyboard has no Shift+Enter, and Enter makes a block | |
| Fold and unfold a block | Ctrl/Cmd+Up, Down | the arrow beside the bullet | |
| Zoom into a block | Ctrl/Cmd+O | Block menu, Open block | |
| Zoom out of a block | Ctrl/Cmd+Alt+O | the breadcrumb above it | |
| Open a link in the text | Ctrl/Cmd+O | tap the link while the block is not edited | |
| Show the pages kept open | Ctrl/Cmd+Shift+\ | Toolbar, Kept open | `navigation-bar.spec.ts`: "a page kept open hangs from its pin, leaves the page in use, and back closes it" |
| Comment on a block | Ctrl/Cmd+Alt+M | Block menu, Add comment | `comments-phone.spec.ts`: "a thread is written, read, replied to, resolved and closed by touch" |
| Keep a search result open beside the page | Shift+Enter | open the page, then Page menu, Keep open | |
| Daily notes, all pages, graph, settings, theme | Alt+D, A, G, Ctrl/Cmd+comma, Alt+T | The menu | `navigation-bar.spec.ts`: "the menu has everything once, and settings are one press in it" |
| Today | Alt+D, except on the page of a day: there the feed starts at that day | Navigation bar, Today; from `md` up the menu, Daily Notes | `navigation-bar.spec.ts`: "today, search, notifications and menu do their jobs" |
| Paste without formatting | Ctrl/Cmd+Shift+V | none: the system's paste menu decides | |
| Text size | Ctrl/Cmd+plus, minus, 0 | the browser's own setting | |
| Delete a query block | Backspace on its empty first field | Block menu, Delete query | `queries.spec.ts`: "a query block is deleted from its menu by touch" |
| Select several blocks, or all | Shift+Up, Shift+Down, Ctrl/Cmd+A | none: by touch, blocks are chosen one at a time | |
