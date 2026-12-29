# 23. A language model suggests new pages, and never makes one

Date: 2026-12-28

## Status

Accepted.

## Context

A dictated text mentions things that deserve a page and have none yet: a person, a book, a
method. Links to pages that are there need no language model
([22](0022-a-person-confirms-links-in-a-dictated-text.md)). Telling a name that matters from an everyday word
does.

Three small models were tried with 14 notes that have 17 such names. Qwen3 4B found 16 and
offered 2 wrong ones, and Qwen3 1.7B found 8. Gemma 3 4B found 14 and offered 7 wrong ones. 4 of those 7 were not
in the note at all, but in the example that the model had been given. Each note took 1 to
7 seconds on 4 processor cores.

## Decision

- No model is inside Athens. There is one set of settings for a language model
  (`languageModel`): an address that speaks OpenAI's API, a model, and a key that stays on
  the server. The chart can run one, as it can for speech and for the search by meaning.
- All features that need a language model share it, through the library
  `athens.lib.language-model`. That knows how to ask, and each feature brings its task.
- Each feature has a switch, because they send different things. Clean up sends the blocks
  that somebody uses it on. This one sends every dictated text, so it is off by itself.
- It is a request of its own (`POST /api/v1/suggested-pages`), asked beside the one for pages
  that are there. The offers of those do not wait for it.
- The server checks what the model says. A name counts only when the text has it, word for
  word, and no page has it as a title or in a link. Five at most stay.
- The answer is asked for as JSON in words, not with `response_format`, because the services
  differ in which forms of that they take.
- New pages are in the same card, below the others, and are not picked beforehand. When the
  same words can lead to a page that is there, only that is offered.
- When the language model does not answer, a message says so. At first nothing showed, as when
  there is no name. The first installation could not reach its model, and nobody could tell.

## Consequences

An installation with this setting sends every dictated text to that service. Nothing else of
the graph goes there.

A model that thinks before it answers is too slow on a small machine: with thinking on,
Qwen3 4B took over 60 seconds for 5 of 10 notes. There is no common way to turn that off in a
request, so whoever runs the model does it. The server of the chart has it off.

The page is made by the link, as with every link that somebody types. Undo takes the link
back, and the empty page stays.
