---
name: athens-docs
description: Writes and copy-edits Athens documentation, docstrings, and code comments. Use for every new or changed docstring in a library, before a review, and when someone says that text is hard to read or full of history.
---

# Athens docs

Docs tell a reader what is true. They do not tell how it became true.

Write first. Edit second, as a separate pass with this file open. The person who
wrote the text misses its faults, so a second agent does the edit when one is
available.

## What to leave out

- History: what the code did before, which bug a line fixed, who asked for it.
  That goes in the commit message.
- Plans: phases, tickets, "not yet", "for now". A plan is a file in `plans/`,
  which git ignores. No document, comment or commit refers to it.
- The implementation, in a docstring of `core`.
- Arguments. State the rule. Give a reason only when a reader would break the
  rule without it.

A constraint is not history. Keep "The browser asks for permission only inside a
click handler". Drop "We found that Firefox ignored the request".

## How to write

- Start a docstring with a verb: Returns, Checks whether, Adds, Removes, Opens.
- Then say what the caller cannot guess: nil, an empty list, an unknown id.
- Use one name for one thing, in every docstring of the library.
- Write short sentences, 25 words at most. Give each its own subject and verb.
  "Nil when empty" becomes "Returns nil when the list is empty".
- Name who acts: "The caller applies them", not "They are applied".
- Use a short common word: use, start, about, before, get, show.
- Put code in backticks: names, keywords, maps, vectors. Codox reads bare
  `[text]` as a link and drops the brackets.
- Use a list for three or more parts.
- Do not use semicolons, dashes that join sentences, or "not X but Y".

## Example

Before:

> The signed-in person's records, newest first, archived ones too; empty when
> there are none or nobody is signed in.

After:

> Returns the notifications of the signed-in person, newest first. Includes
> archived ones. Returns an empty list when nobody is signed in.

## Check

1. `npm run docs` makes the pages of the libraries in `target/docs`. `npm run website` shows the
   website, whose pages are in `website/src/content/docs`.
2. `npm run lint:docs` checks their text. It must report nothing. Rewrite the
   sentence. Do not turn off a rule. Add a word to
   `.vale/styles/config/vocabularies/Athens/accept.txt` only when it is a name.
3. Read the page as someone who has never seen the code. After each sentence ask:
   can I use the function without it? If so, delete it.
4. Compare each claim with the contract test. The edit must not change a promise.

Sources: [Google: timeless documentation](https://developers.google.com/style/timeless-documentation),
[Google: API reference comments](https://developers.google.com/style/api-reference-comments),
[Diátaxis: reference](https://diataxis.fr/reference/), and
[Simplified Technical English](https://asd-ste100.org).
