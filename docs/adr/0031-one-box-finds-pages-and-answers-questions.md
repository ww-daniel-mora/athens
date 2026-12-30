# 31. One box finds pages and answers questions

Date: 2026-12-30

## Status

Accepted. Replaces the two views of the search box in
[30](0030-ask-looks-up-first-and-a-model-answers.md).

## Context

Search and Ask were two views of one box, with two shortcuts and a line to go from one to the other.
Whoever wanted something had to choose a kind of search first. Enter on a question in search
made a page with the question as its title.

An answer takes seconds, uses a graphics card or costs money, and is wrong at times. A list of
pages is there at once, and most searches are for a page that somebody knows.

## Decision

- There is one box with one shortcut. Asking is a row in its list, like creating a page.
- A text is a question when it ends in a question mark, or when it has three words or more and
  starts with who, what, when, where, why, how, which or whose. This is a rule that people can learn.
  A model that decides would be slower than the list.
- A question that is in no page title is asked by itself, one second after the last key. Its row is
  the first, so Enter asks at once. A page title that has the words always goes first, and then
  nothing is asked without a click.
- The answer has a place of fixed height, there from the moment the text is a question. So
  no row moves when the answer comes. A long answer scrolls in its place.
- Other words drop the answer that is on its way. The server works on one question of a person
  at a time: a new one interrupts the one before, and with it the request to the model.

## Consequences

Somebody who stops in the middle of a question asks the model for nothing. With a paid model that
costs money, and what was typed goes to the model without Enter. Only an Athens with
`languageModel.ask` does this, and only in graphs that the person opened to agents.

Words that ask are known in English only. In other languages the question mark counts.

Closing the box does not reach the model. It ends its answer, which takes some seconds. The web
server does not notice that a browser went away while it works on the request.
