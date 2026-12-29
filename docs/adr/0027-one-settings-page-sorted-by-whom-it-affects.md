# 27. One settings page, sorted by whom a change affects

Date: 2026-12-29

## Status

Accepted.

## Context

Settings were in a window with two tabs, in a window of the graph, and in menus. Each setting
stood where it was built. A switch did not say whether it changed this device, your account, one
graph or the whole server. What an agent may do needed two settings in two places.

## Decision

- Everything that is set and then stays is in Settings. It has a list of sections, and one
  section shows at a time.
- The list has four groups: you, this device, the open graph, and the server. Each section says
  below its title whom a change affects.
- Someone who is not an administrator does not see the group of the server. Who is not an owner
  sees the name and the people of the graph, and cannot change them.
- A search finds a section by its title, its group, or the name of a setting in it. Whoever adds a
  setting adds its name to the section in `views/pages/settings.cljs`.
- A change counts at once, and a text is saved when you leave its field. There is no button for it, so
  beside the title of the section it says "Saved", or "Not saved" when the server refused.
- What someone changes while they work stays where its result shows: comments, the sidebars, the
  options of the map, and what is about one page. Dark mode is in Settings and in the menu at your name.
- A menu can open Settings at a section. The menu of the graph does so.

We also drew one page with tabs, and a window for each of the four. The tabs hold only a few
groups, and the windows leave three places to look.

## Consequences

On a phone a section is one tap further away, as the list and the section take turns.

The name, the color and the people of another graph can be changed only after opening it.
