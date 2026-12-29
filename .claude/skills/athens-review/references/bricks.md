# Reviewing design: bricks

A brick is one feature or library, in one folder, with one front door. A fresh
reader finds it from the folder names, learns it from its `core` and its
contract test, and never has to open `impl`. `features/right_sidebar` is the
example to copy.

## Four questions for each brick

1. **Can you say what each public function promises in a few short sentences?**
   Write them down before reading the code, from the name, the docstring and
   the contract test. If you cannot, the function does too much or is misnamed.
   If the code does something else, that is a bug and a design miss.
2. **Could it stand alone?** Look at what it needs. Each need should be
   something it uses, not something it happens to sit beside. A contract test
   that has to set up another feature shows a need that should not be there.
3. **Is each rule in one place?** Name the one function that enforces it.
4. **Does anything outside know how it works inside?** Storage keys, element
   ids, the order of events and the shape of saved data are inside.

## Numbers

`node .claude/skills/athens-review/scripts/measure-design.mjs` prints them. They
say where to look, not what is wrong. Compare a change with the branch it came
from; a number on its own means little.

| Number | What it can show |
|---|---|
| Everything a brick needs | Whether it can stand alone. It should fall. |
| Used by many and needs many | A place that knows too much, where a change spreads |
| Changed often and long | Where the next bug is likely. Read these files first. |
| Changed together, in different folders | One responsibility in two places |
| Public definitions with a docstring | How much a reader has to guess |

## Search by meaning

Describe one idea in plain words, such as "close the right sidebar", and search
for it by meaning: `node scripts/search-by-meaning.mjs "close the right sidebar"`
prints the ten nearest pieces of code and the number of areas that they come from.
One folder should answer. When many do, and the code is
documented, details have leaked: open the results and name what each of them
knows that it should not. Callers that only ask the brick to act are fine.

## Contract tests

- They use the public functions and nothing else of the brick.
- Read aloud, the names and `testing` texts are the promise: "removing an item
  closes the sidebar when it was the last".
- Each one has been seen to fail. Break the code on purpose, once.
- They stub only what is outside the browser or the process.
