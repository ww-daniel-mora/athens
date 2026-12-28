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
| Search | Ctrl/Cmd+K | Navigation bar, Search; from `md` up the left sidebar, Find or Create a Page | `navigation-bar.spec.ts`: "today, search, notifications and menu do their jobs" |
| Show the left sidebar | Ctrl/Cmd+\ | Navigation bar, Menu; from `md` up the toolbar, Show navigation | same |
| Turn a block into a checkbox | Ctrl/Cmd+Enter | `/`, Todo | |
| Bold, italic, strikethrough, underline, highlight | Ctrl/Cmd+B, I, Y, U, H | type the marks, such as `**` | |
| Break a line inside a block | Shift+Enter | none: an on-screen keyboard has no Shift+Enter, and Enter makes a block | |
| Fold and unfold a block | Ctrl/Cmd+Up, Down | the arrow beside the bullet | |
| Zoom into a block | Ctrl/Cmd+O | Block menu, Open block | |
| Zoom out of a block | Ctrl/Cmd+Alt+O | the breadcrumb above it | |
| Open a link in the text | Ctrl/Cmd+O | tap the link while the block is not edited | |
| Show the right sidebar | Ctrl/Cmd+Shift+\ | Toolbar, More, Show right sidebar; from 900px up its own button in the toolbar | `right-sidebar.spec.ts`: "a saved sidebar is there after a reload, and a phone drawer starts closed" |
| Comment on a block | Ctrl/Cmd+Alt+M | Block menu, Add comment | `comments-phone.spec.ts`: "a thread is written, read, replied to, resolved and closed by touch" |
| Open a search result in the right sidebar | Shift+Enter | open the page, then its button "Open in right sidebar" | |
| Daily notes, all pages, graph, settings, theme | Alt+D, A, G, Ctrl/Cmd+comma, Alt+T | The left sidebar | `navigation-bar.spec.ts`: "Daily Notes in the drawer closes it when the feed is already open" |
| Today | Alt+D, except on the page of a day: there the feed starts at that day | Navigation bar, Today; from `md` up the left sidebar, Daily Notes | `navigation-bar.spec.ts`: "today, search, notifications and menu do their jobs" |
| Paste without formatting | Ctrl/Cmd+Shift+V | none: the system's paste menu decides | |
| Text size | Ctrl/Cmd+plus, minus, 0 | the browser's own setting | |
| Delete a query block | Backspace on its empty first field | Block menu, Delete query | `queries.spec.ts`: "a query block is deleted from its menu by touch" |
| Select several blocks, or all | Shift+Up, Shift+Down, Ctrl/Cmd+A | none: by touch, blocks are chosen one at a time | |
