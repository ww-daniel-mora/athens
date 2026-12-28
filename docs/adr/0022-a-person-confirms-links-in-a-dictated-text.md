# 22. A person confirms the links in a dictated text

Date: 2026-12-28

## Status

Accepted.

## Context

Nobody says square brackets. A dictated text mentions pages by name, or in other words,
and has no links to them. The search by meaning ([18](0018-search-by-meaning.md)) can tell
which title a phrase is close to, but it is often wrong. Of 33 mentions in 42 sentences,
with 50 pages, it found 25 and offered 11 that nobody meant. With 1,050 pages it offered 45
of those.

## Decision

- The server finds the pages, because the browser has only a part of the graph. It is a
  request of its own (`POST /api/v1/mentions`), after the text is in its block. So a slow or
  absent service never holds up a dictation.
- A page is found by name when the text has its title, or words that a link in the graph
  shows for it. These are picked beforehand. All others are offered but not picked, five at
  most.
- Nothing becomes a link before a person says so.
- A link keeps the words: `[as said][[Title]]`, a form that Athens could read already. No
  other list of names is kept. The links in the graph are that list, so a name that someone
  confirms is known from then on, and goes when the last link with it goes.
- A phrase is compared together with its whole sentence. Alone, "way home" is close to any
  page about a home. With the sentence, 11 wrong offers remain of 46.

## Consequences

An installation with search by meaning sends the titles of all pages to that service when
the first text is looked at, and then each dictated text, in phrases. The vectors of the
titles are kept in memory, so the first text after a start takes longer: 1.7 s for 1,050
titles, and about 60 ms for each sentence after that.

In a large graph many titles are common words, and more offers are wrong.
