# One character for Athens, and its menus

The design as a separate designer handed it in. The pictures are drawings, made before anything was built.

Direction 1, "Nameplate", is chosen, as the default of several themes. The menus come first, in the look that Athens had. Colors, corners and typeface follow with the themes.

Built differently: "Edit appearance" is gone, because it only opened Settings. The line under the name also says when the connection is lost.

Since [ADR 34](../../docs/adr/0034-one-door-to-everything-that-is-not-writing.md), the menu at your name, the menu of the graph and the bar with its "…" are one menu behind the name of the graph. `one-door-phone.png` and `one-door-computer.png` are the drawings of it.

Drawings, not built, not tested with anyone. Pictures: `three-directions.png`, then `recommended-computer.png`, `recommended-computer-2.png`, `recommended-phone.png`, `where-things-go.png`.

## A. Why it feels like two apps

1. **One subject, two menus.** Settings and dark theme are bottom left; Help, the bell and you are top right. (`d01`)
2. **Words on the left, bare icons on the right.** The sidebar says "All Pages". The top has five icons in a row.
3. **Two menus for one page.** The "…" by the title has six entries. After scrolling, the page's name opens another menu with two of them. (`node_page.cljs`, `location-actions` in `app_toolbar.cljs`)
4. **The top bar belongs to nothing.** It floats over the page and over the right sidebar, so with two pages open its buttons sit above the wrong one. On Daily Notes it shows "Dail…". (`d09`, `d05`)
5. **Every menu is made differently.** The page menu has icons, the menu at your face is smaller and has almost none, notifications have a close button in the middle. (`d02`, `d07`, `d06`)
6. **The phone has three "…" on one screen**: top right, by the title, in the bottom bar. (`m04`)

## B. The character

What works in the graph menu: the color means something, a name comes with one quiet fact, and the rows have room.

> **Athens is a place that you keep, for years, alone or with a few people. It always tells you where you are and who else can read it. It speaks like a good label: a name, then one plain fact.**

Four rules follow. Each one forbids something.

- **Color belongs to someone.** A graph, a person, or a link. Gold means new, red means recording or an error. No color for decoration.
- **A name before an icon.** No row of bare icons where there is room for words.
- **One place for each owner.** The graph's color holds where you can go. The white sheet holds this page and what you do to it. You are at the bottom of the menu.
- **Facts, not cheer.** "No open tasks", not "All caught up. Nothing matches this query right now."

Typeface: Commissioner (open source, one file to host). Page names use its flared cut; menus use the plain one.

## C. Three directions

| | Character | Weak point |
|---|---|---|
| **1. Nameplate** (recommended) | The graph's color holds the menu; the row you are on opens into the page | The color is always there |
| 2. Index | Words on lines, like the index of a book | The two menus stay; the graph menu becomes the odd one out; the words do not fit a phone |
| 3. Within reach | The phone's bar on the computer, talking first | The bar covers the end of your notes; its color says nothing about the graph; the pointer has further to go |

Only Nameplate takes its rules from the menu you like.

## Where everything goes

| Today | New place |
|---|---|
| Menu button; Find or Create a Page, Daily Notes, All Pages, My tasks, Shortcuts | Same |
| Graph | Same, called Map |
| Bell | Left menu; in the corner when the menu is hidden |
| Microphone | Far right of the page's top line, always |
| Comments, right sidebar | Page's top line, with words (icons only when narrow) |
| Page name after scrolling | Same, with the whole "…" menu |
| Faces | You: bottom left. Others on this page: beside Comments. Everyone: menu at your name |
| Copy link to page | Page's "…" menu |
| Copy link to workspace | Graph menu |
| Edit appearance, Help, Dark theme, Settings | Menu at your name |
| "Athens", version | Menu at your name: "Report a problem", "What is new in Athens" |
| Phone: "…" top right | Gone; two buttons there, Help at your name |

**Not in Athens today:** the line under a page's name; the date and the number of pages in the left menu; the × on the right sidebar on a computer; the new wordings above. The graph menu is being built now. "Show Local Graph" is drawn as "Show Local Map", to match Map.

**Different from the graph switcher's plan:** show the name also when there is only one graph. It gives the menu its color and voice. The place is unchanged.

## D. What it costs

**To relearn:** the bell and your face move from top right to the left. Help, Settings and Dark theme take one click more; Settings and Dark theme keep their keys, Help has none today. When the menu is hidden, you see others only if they are on your page. When the right sidebar opens, Dictate moves left with the page; Alt+M is unaffected.

**Only styling:** colors, typeface, row sizes, the open row. **New work:** the line under the title, the counts, the folded corner.

Steps:

1. **One "…" menu**, the same before and after scrolling, and "Dail…" fixed.
2. **One look for all menus**: the graph menu's rows, names and spacing.
3. **Your name at the bottom left**, with its menu. Help, Settings, Dark theme and the links move there.
4. **The bell to the left menu; the top line belongs to the page**, with words, and ends where the right sidebar begins.
5. **The graph's color** in the menu, the open row, the folded corner, the phone's bars. Needs the graph switcher.
6. **The typeface and the line under the title.** Easy to leave out.

Steps 1 to 4 fix the split. Steps 5 and 6 give the voice.

## Checked and not checked

Contrast was calculated for five graph colors, light and dark: quiet text on the menu is at least 4.7:1. A color someone picks freely could fail, so offer a fixed set.

Not drawn: All Pages, Map, Daily Notes on a computer, the comments rail, tablets, long graph names, recording. Your own face beside the line you are in, which Athens shows today, is left out.
