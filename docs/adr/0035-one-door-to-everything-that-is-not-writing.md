# 35. One door to everything that is not writing

Date: 2026-12-31

## Status

Accepted. Changes [ADR 27](0027-one-settings-page-sorted-by-whom-it-affects.md) in one point: no menu
opens Settings at a section any more.

## Context

On a phone, the button of the menu was at the bottom and its drawer came from the side. The button of
the graph was at the top and its menu came from the bottom. Settings had two ways in: one went to its
list, the other one to a section in it. The menu of the graph did not have the view of the graph, which
was called Map and was elsewhere. So where you pressed did not tell what would open, or where.

Two designs competed. One put everything behind a single button. The other one gave the graph, the page
and the person a menu each. Their designers looked for faults in each other's design before the choice.

## Decision

- One button opens one menu. It has the tile and the name of the open graph on it, so that it also says
  where you are. On a phone it is at the right end of the bar at the bottom.
- Whatever is not writing is in that menu, once. Only what belongs to the page is on the page: its menu,
  who is on it, and what is kept open beside it.
- The first row of the menu is the open graph, and pressing it shows all graphs, with **New graph** last.
  At first the other graphs were tiles at the foot of the menu. There they looked like places of the open
  graph, and many of them had no room for their names.
- A menu opens at the button that was pressed. The bar of a phone stays in use under its sheet. The sheet
  is one thing that shows the menu or the notifications, so two can never be open.
- Settings has one way in, and opens at its list. Its close button is at the same place at every depth,
  and closes all of it.
- The words of the bar show while a sheet is open and while a finger is held on an icon. Before, a new
  phone began with the words, and a button at the end of the bar switched them.
- What was the right sidebar is what you keep open. A pin with a number opens it, and is there only while
  something is kept. On a phone it is a card over the upper half of the page.
- Once the title of a page is scrolled away, a thin line at the top of a phone names the graph and the
  page. In the daily notes it names the day at the top edge, and its menu is that of this day.
- Map is called Graph view again, and is in the menu under the name of the graph.
- A theme places the button with the property for the graph. In a theme with a left menu, the menu
  stands open there. The part `account` is gone. A theme that still places it works as before.

## Consequences

Someone who leaves a section of Settings has to go back to it through the list.

To change the people or the color of the open graph takes one press more than from the old menu of the
graph.

While a block is edited near the title, the thin line does not show, since it would cover the title.
