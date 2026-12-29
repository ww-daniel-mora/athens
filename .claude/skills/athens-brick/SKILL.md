---
name: athens-brick
description: Turn part of Athens into a brick, a small library with one front door, a hidden implementation and a contract test. Use when converting namespaces or adding a feature or library folder.
---

# Make a brick

A brick is a folder in `features` (something a user sees or does) or `lib`
(something code uses). Copy the shape of `src/cljs/athens/features/right_sidebar`
and `test/athens/features/right_sidebar/core_test.cljs`. Read both first.

| File | Holds |
|---|---|
| `core` | The front door: every public function, each with a docstring. Only a docstring when all that others use is in `view` |
| `impl/` | What is behind the door, when it does not fit in `core`. Nobody outside requires it. |
| `view` | Only in a feature: what the page frame puts on screen |
| `core_test`, in the same folder under `test` | The contract. Requires `core` and nothing else of the brick. |

Write no function whose only job is to call another of the same name. A library
of about 150 lines or less is `core` alone, with private helpers. Use `impl`
when it hides something: storage, events, a second concern.

A `lib` brick needs no Athens code except other `lib` bricks.

Do the steps in order. Each ends with something to paste in the report.

## 1. Find the API that is really used

Run `node scripts/brick-uses.mjs OLD.NAMESPACE ...`. Paste the lists. The
functions used from outside are the only candidates for `core`. Read every
caller in the list before going on.

Then search for the brick's rules by their values and words (a format, a limit,
a pattern, a message), not only by the namespace. A second copy goes away.

## 2. Write the promises, before any code

For each function in `core`, one to three short sentences, from the caller's
point of view. Say what it does, and what comes back when there is nothing to
find. Do not say how.

- If it takes more than three sentences, or an "and" joins two jobs, split it.
- If two functions promise the same, keep one.
- If every caller does the same thing with the result, the brick should do it.
- Name it for what the caller wants. `-value`, `-2`, `helper`, `util` and
  `handle` say nothing.
- Data that crosses the door is described in the docstring of `core`, and is
  not the shape it is stored in.
- If a function takes and returns the whole app state, promise that the rest of
  it is left alone, and test that for each such function.
- Try each "nil when it is not an X" on input that is almost an X before you
  write it: an impossible day, extra text at the end, the format of the function
  beside it. If the old code accepts it, that is a bug to report.
- An instant says in which time zone.
- Say exactly what makes two things "the same" or "twice". If the brick ignores
  or overrides an input, say so.
- A command promises what it does with an argument it does not know: a kind, id,
  name or place.
- What a test shows and no promise says, such as "never opens a closed sidebar",
  is a promise. Write it down.
- A default, and any count or filter that shows in more than one place, is one
  function that all of them use.

Then edit the docstrings with the `athens-docs` skill, as a separate pass.

Paste the list of promises.

## 3. Write the contract test

One `deftest` per subject, one `testing` per promise, worded so that they read
as sentences together: `removing-an-item` / "closes the sidebar when it was the
last". Expected values are written out, not computed with the code under test.
Test the edges the promise names: nothing there, twice, the last one.

These words in a promise each need a certain test:

- "newest", "first", "in order", "replaces": two or more items, so that the
  place shows.
- "the view follows the answer": read it inside a reaction (`r/track!`), make the
  change, `r/flush`, and look at every answer. A plain read always recomputes, so
  it proves nothing. Do it for each kind of change that alters the answer, such as
  deleting the thing an answer points to, and for the way back: making it again.
  Then change something that has nothing to do with the answer, and see that the
  view stays still. Subscribe in `core`; reading `@app-db` there draws every view
  again at each change of anything.
- "every", "all": include an item that is hidden, broken or already gone.
- "one step to undo": test it for every command that says so.
- "leaves X alone", "only", "changes nothing": check X too, not just the thing
  that changed.
- "each", "both", or two functions that mirror each other: test every side in
  full.
- Anything that adds: say and test what a repeated id and a full list do.
- Every "nil when" has a nil case. Every key of returned data is checked, also
  when an argument is not its default.
- In test data no two fields have the same value and no text is empty, or a
  mix-up of the two passes.
- A yes/no question: also something close that gets a no.
- Every start the docstring allows, an empty map included. Use ids like the
  app's own, not 1, 2, 3.

Keep every existing test of this code. Move it to the contract if it uses only
the front door, or beside the inside part it checks, as `impl/NAME_test`, if that is worth
keeping.
Never delete one because it fails.

## 4. Move the code

Move with `git mv`, then change. Behaviour stays the same. Change every caller
to `core`, and delete the old namespaces: no forwarding file is left behind.
A re-frame event or subscription that only the brick uses is `::name` inside
`impl`; callers use a function of `core`. Mark every namespace besides `core`
`^:no-doc`: the published docs show `core` only.

After writing `core`, look in `impl`, `view` and the callers for code that does
the same as a promise, and use the promise instead. Check that every name in a
docstring you moved still exists.

If you remove a `try`, list what it caught.

An event name that outside code registers against, or that is saved or sent to
the server, keeps its name. Say which.
A new name that is saved or sent to the server, such as an op type, is a plain
one (`:right-sidebar/open-item`), never `::name`: moving `impl` would change what
is written. Test the saved names once.

## 5. Prove it

Run these and paste the last lines of each:

1. `npx --yes yarn@1.22.22 -s lint` : no findings; `yarn style` : nothing to
   reformat
2. `npm run -s docs && npm run -s lint:docs` : nothing reported
3. Your runner's `unit` (browser side). For `.clj` and `.cljc` also the server
   suite, with the command in your task.
4. If a view or a caller in `views` changed: your runner's `build`. The unit run
   does not compile views.
5. **Break it on purpose.** For each promise, so each `testing` and not each
   `deftest`, make one change in the brick that breaks only that promise, run,
   and see that `testing` fail. Several breaks may share a
   run when they fail different tests. Then restore and run again. Paste a
   table: change, test that failed. Go through the list of all promises, not
   the number of failures: one that did not fail is not proven.
   With more than ten breaks, put them all in the source behind one switch and
   run them in one go, with one async `deftest` per break. Karma hides the
   console, so report through failure messages. First run with no break switched
   on: nothing may fail. Remove the switch afterwards.
6. `clojure -M:cljstyle check` on the files you changed: no file that was clean
   before is reported.
7. `git grep` in the whole repository, documents too, for the old namespace, the old
   event and subscription names, and the DOM ids the brick owns: nothing left.
   Delete comments at callers that repeat what a docstring now says.

## Stop and report instead of guessing when

- a caller needs something you cannot say in a promise
- keeping the behaviour would keep a bug. Report the bug, with the answers to
  `athens-review/references/bug-design-questions.md`, and do not fix it here.
  In a round that fixes findings, fix it in a commit of its own, test first.
- a file you must change is listed as busy in your task
- a check can only pass by weakening it, adding an exception or skipping

## Report

The lists of step 1, the promises, the results and table of step 5, bugs found,
anything not done or not verified. Say "not done" plainly; it is not a failure.
List every change in behaviour, however small, there and in the commit message.

## Learned from earlier bricks

Read these. Each one was a real miss.

| Miss | Do this |
|---|---|
| A public function was left out of the contract test, and nobody saw it until the check ran | Run `npm run -s lint:bricks` before reporting, not after |
| All tests passed at the first run, which proves nothing | Do step 5.5 |
| A number was kept as text because that is how it is saved, and the component got text | Convert in `impl`. The front door gives the type a caller expects. |
| The view needed `core`, and what the view shows needed `core` too: a cycle | Put the view in `view`, which only the page frame requires |
| Events were registered through a helper function, and `lint:re-frame-names` could no longer see them | Write `rf/reg-event-fx`, `rf/reg-sub` and `rf/reg-fx` out for each name. A helper may build the handler. |
| One lint was run, not all of them | Run every check of step 5 and paste its last lines |
| `core` repeated every function of `impl` under the same name, so each idea was written twice | Small library: `core` alone |
| Three new lint warnings were reported as "27, not compared" | There are none now, and the lint fails on one. A number that you did not compare is not a result. |
| "Restored, not run again" after breaking the code on purpose | Run the tests once more after restoring. That run is the result that counts. |
| Each test was seen to fail once, but five promises inside those tests could be broken unseen: the redo half was never tested like the undo half | One break per promise. See the word list in step 3. |
| "Newest" was false for a db that was never reset; the test passed because the ids 0 to 24 happen to sort | Start from what the docstring allows, with real-looking ids |
| A command worked from an empty app state only, or threw the rest of the app state away, and every test passed | Test a command from a state that has other keys too, and look at those keys afterwards. This goes for events behind a command as well as for functions that take the state. |
| "Stays still when something else changes" was tested only while the answer was no | Test it for both answers |
| A moved comment said something about a library that was not true | Check it in the library's source, or delete it |
| `client:test` ended early on a busy machine, with "SUCCESS" and exit code 0 | The result counts only when it reads "Executed N of N" |
| Closing one sentence could close all of them, and every test passed: an old test about two at once was not carried over whole | When you replace an old test, list its assertions and say where each one is now |
| "From any field" and "does nothing" were tested on one field | Go through every state with `doseq`: nothing open, first, middle, last |
| Every caller turned the number that a callback could read into a name | Give a callback what every caller works out in it |
| A command closed at once but sent its events later, and the docstring did not say so | Say what has not happened yet when the function returns |
| The library kept its state in an atom, and work that waited for another id could be thrown away unseen | Private atoms are tested like the app state: two ids busy at the same time, each with something waiting |
| A public function and an event did the same, and callers used only the event | After changing the callers, look again at which functions of `core` they use |
| Work given to the library sometimes ran inside an event handler, where `dispatch-sync` is refused | Say what a function that you are given must not do, for every place that calls it |
| Keys were taken out of an answer (the name of a property, all that a list entry holds) and no test failed | List what each caller reads from the answer. Each of those keys is in the docstring and in a test. |
| "The block itself is one of them" was false for a property | Test each promise on something that is almost the case |
| An order was tested by comparing sets | Compare the vector, with at least two items of each kind |
| A strange piece of moved code got a comment that explained its bug | Take out what does nothing, and report the bug. Do not write it down in the code. |
| A brick in `src/clj` got no page in the docs, and `lint:docs` never read its text | The docs are made from `src/cljc` and `src/cljs`. Code that needs nothing of the JVM goes in a `.cljc` file. See that `target/docs` has the page. |
| A schema and a function were tested with one status and one short text | At least two values for each argument: a large one, a long one, a nested one |
| A caller that needs only a title asked for the title and the text, so the toolbar drew again at each saved text | For each caller, compare what it reads with what the question holds. What it does not read can make it draw again. |
| An order was promised by a number that is not in the answer | Promise an order only by what the caller can see, or say that there is none |
| A lookup by name was tested with the right name and a very different one | Also test the start of the name, and another case |
| "These places do not count" was true for the usual forms and not for four rare ones, which only a private comment knew | Try each exclusion on input that nearly fits. What stays wrong is said in the docstring and has a test |
| Three conditions inside moved code could be broken unseen, though each promise had a break | When the code has regular expressions or nested conditions, also make one break per branch |
| The published page listed every macro twice | Open the page of the brick in `target/docs`: each name is there once |
| A list, a map and nil as parts of a message were not tested, and the server and the browser print them differently | For a `.cljc` brick, test nil and nested values on both platforms, and say where the answers differ |
| "Never holds what people wrote" was said of the message, but an exception's data is written too | A promise about privacy covers every argument that is written or sent |
| A docstring's example of a form was read off a regular expression and was wrong | Each example in a docstring is an input in the contract test |
| A caller handed the moved code blocks of another shape, and it had always thrown there | Before the promises, run what each caller passes through the old code |
| Uids with digits, names with a space, and a second match in one text were in no test of a regular expression | For each regular expression, test uids as the app makes them, a name with a space, and two matches in one text |
| "In order at every level" had one block at the deepest level | At least two at each level, stored in another order |
| Strange results of moved regular expressions became tests, so they looked like promises | A test holds only what a docstring promises. Report the rest |
| One caller changed the uids before it called, the other did not, and it threw inside an embed | Compare how each caller makes its arguments |
| A longer condition in a `cond` made `cljstyle` move a whole block, in a file that another branch changes | Keep the new condition no longer than the old one, or bind it in the `let`, then check the diff |
| A docstring said when the answer is nil, and the table in the contract test said otherwise | Look up each "is nil" and "does not count" of a docstring in the test |
| A value that depends on the computer was worked out once, when the page loads, so a test saw only Linux | Work it out when it is asked for, and test each kind of computer |
| The new list knew the keys, but some callers still read them on their own | After changing the callers, look for each answer of the brick that nobody reads |
| "Every" left out keys that the same handlers treat | Say in the docstring what counts and what does not |
| A new browser test clicked a button that a phone has in a menu, and failed only on GitHub | Run a new browser test with `playwright.mobile.config.ts` too |
| One reader replaced several patterns and was narrower than one of them: a name with an unmatched `]]` was no longer read | Before you replace a pattern, list what it accepts that the new code refuses, and test each |
| A function kept a second form for its old callers, and that form broke a link | Change the callers, and keep one form |
| The commit message named a change for a function that the diff did not give it | Write the changes in behaviour from the diff, and check the old answer of each function you name |
| `npm run docs` ended with exit code 0 and wrote no page for the brick: Codox could not read a specter macro in its `.cljc` file | Look for `Could not generate` in the output, and for the brick's page in `target/docs` |
| A caller got new code and no test touched it: always giving nil passed all tests | A caller whose logic you rewrite gets a test of its own |
| "At any depth" was tested only in the places that the example names | For "any", "each" and "at any depth", put one in a place that no example names |
| The brick kept the old uid beside the new one, and callers chose between the two by hand | Look in the callers for each key that the brick writes. When a function of the brick answers the same, take the key out |
| A sentence in a docstring said what callers do | A docstring says what the function does and what it must be given |
| A `.cljc` brick in `src/cljc/athens/features` got no page in the docs: `:docs` in `deps.edn` did not list its folder | Add the folder to the `:source-paths` of `:docs`, and see that `target/docs` has the page |
| A test of "does not make the change" could not fail: the function only got a value | Write no test for what the arguments make impossible |
| `yarn lint` stopped on a deleted file that git still listed | Stage a deletion before the lint |
| What `put` promises was tested for a new property only, and `clear` only for one with text | A command with two ways through it has each promise tested on both, and a removal is tested on an empty value too |
| One more place still built the same operations by hand, with other calls | Search for the calls that the brick wraps, not only for the old names |
| Twelve callers wrapped the answer of the brick in the same three lines | When callers repeat the lines around a call, give those lines one name too |
| "All accounts" was tested with two, so keeping only two passed | For "all" and "every", use at least five, two of them alike |
| The last reader of a saved setting went, and the code that writes it stayed | Then take out what writes it too |
| The docstring of another file still named the old users of what moved | After changing the callers, search the docstrings for their names |
| Namespaces that gained a `require` of the brick closed a cycle through `athens.db` and `athens.subs`, seen only at the first compile | Before the move, follow the requires of the brick and of each new user of it, and look for one that comes back |
| An effect moved into the brick and was now loaded in tests that had never had it, so a real one replaced what the test stood in for | List the `reg-fx` that the brick's events now require, and stand in for each in the tests that dispatch them |
| `git mv` of a test followed by twice as many new lines in it was no rename to git | Keep the moved test beside the inside part, and write the contract test in a new file |
| A test was left out when the code of its subject moved, and all that was left passed | Compare the list of `deftest` names before and after a move, and say where each missing one is now |
| Timers and clean-ups in moved code could be taken out unseen | Break each timer and each clean-up in moved code once, and see a test fail |
| `core` had functions that the approved promises did not name | Before committing, compare the functions of `core` with the approved promises, and report each difference |
| An order was tested with names that were in alphabetical order, so sorting them passed | In a test of an order, give data whose order no sort gives |
| A break read `@app-db` in a view in place of a subscription, which a view follows too, so it broke nothing | To break "the view follows", read `(.-state app-db)` |
| A test drew with React's own root, so `r/flush` did not reach the screen, and it passed only beside tests that load `reagent.dom.client` | Draw with `reagent.dom.client`, as the app does, and run the new test namespace alone too |
| A break ended the whole run with an uncaught error or a keyword as the message of `is`, and named no test | A message of `is` is a string, and a test that clicks or types first checks that the element is there |
| A mark that counts over threads was tested with one thread, so looking at the first only passed | Test a number or "any" with two threads |
| A switch was tested one way only, so doing the same both ways passed | Test a switch in both directions, with what it leaves alone |
| What a view offers or draws could be taken out, or offered to everyone, unseen | One break for each thing that a view offers or draws |
| A docstring and a test promised what a view does with its feature off, and nobody had decided it | Decide what a view does when its feature is off before you promise it |
| Functions moved to another file, and one caller kept the old alias, seen only by the lint | After a move, search for each moved name, with any alias in front of it |
| "While it is on its way" passed for a browser that had nothing of the graph, where nothing counts as missing | To test what is on its way, give the browser a part of the graph first: one record that counts what is not here |
| "Moves no cursor when nothing was removed" was tested on a block that had none above it | A "does nothing" test starts where the action would show: give it something to act on |
| Browser tests filtered by a short name ran all of them, because the folder of the worktree has that name too | Filter by path, such as `e2e/types\.spec` |
| The test that the app loads what registers itself covered one kind of registration, so losing the plain block passed | Check that what registers itself is loaded, for every kind of registration |
| One component took the place of another, and a value with no text was drawn filled where it had been empty | When one component replaces another, compare what each draws, also for an empty value |
| A new function had options that only tests used | No option without a caller |
| A test of a menu entry clicked it and looked at once, while the event that it sends was still in the queue | Redefine `rf/dispatch` as `rf/dispatch-sync` around the click |
| "Nil when all is here" was also nil while the thing that was asked about was not here | Try each "is nil" on a part of the graph that lacks the thing itself |
| A rename of an alias by a regular expression (`editing/`) also renamed the event names `:editing/...`, and one caller test found it | Anchor the pattern so that it cannot match a keyword, and search the diff for changed keywords |
| Handlers that moved from a shared file could be broken unseen: only what the promises name was broken | Break each moved handler once too |
| A front door had twice the approved functions | Another library is missing: find it before you commit |
| A public component was only checked to be a function, and a caller that drew it threw | Draw each public component with real data, and each caller of it once |
| The contract test put made-up entries where the old test ran the real ones of two features | A contract test keeps the real subjects of the old one |
| A browser test sent an event as `c.keyword('page', 'rename')`, a search for `:page/rename` missed it, and the event got a new name | Search `test/e2e` for `keyword(` before you rename an event |
| A docstring took back a part of a promise that the owner had approved | A docstring that narrows an approved promise is a question for the owner, not a docstring |
| Tests of a function that chooses a view compared shapes, not which view it chose | Draw it, and assert which view each case picks |
| "Nil while it does not answer" was tested with a server that was silent, and an answer that was a page or an error with a JSON body threw or passed | Let a stand-in for a server vary the status and the body, each on its own |
| "Throws when it does not answer" held for the first call only: after two, a limit on asking gave another answer | Ask at least five times while the other side is silent |
| Another password was tested with short ones, so counting only the first 72 characters passed | Compare two long inputs that differ in the last character, and two different characters that are not ASCII |
| A caller still checked a limit that the library has | Search the callers for the numbers of the library too |
| "Never the token" was tested on one refusal | Test a "never" of the log on each path that writes one |
| A document named the test file that checks a rule, and the check had moved | Search the documents for the name of a test file that lost a test |
| "As part of a larger change" was tested for two of three functions that take a transaction | For each one, throw after it inside the transaction and look that nothing is left |
| An order of refusals was tested with one bad thing at a time | Pass two bad things at once, for each pair that the caller can tell apart |
| A test of a security promise compared two times, and could fail on a busy machine | Look at what makes the time the same, such as one password hash for each try |
| The function that puts the bricks together passed nil and an empty function, and no test failed | One test goes through the whole server for each brick with parts that come from outside |
| A `catch` that lets only refusals through became one that takes everything | Let the function below throw something that is no refusal, and see it come out |
| A `defonce` became a `def` when it moved | Compare the kind of each definition too, not only its body |
| A bug of the old code was written down as a promise, with a test | Report it. A promise says what the owner wants. |
| A brick that only draws got a public function in `core` that nobody needed, because the check asked for one | A brick may have only a `view`. Then `core` is a docstring that says what the brick is and where it draws |
| Five forms kept their error under one key, so a message showed at the wrong form | Each card keeps its own error, and its test checks under which keys the message is |
| A test refused one request of a card, and the others could lose their `:on-failure` unseen | Refuse each request of a card once in its test |
| A promise said "nothing shows when the server does not answer", so a service that was out of reach looked like one that found nothing | Send a failure and an empty answer to different handlers, and assert what the user sees after each |
