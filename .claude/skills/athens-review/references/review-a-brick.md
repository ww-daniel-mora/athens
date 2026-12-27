# Review one brick

You did not write it. Do not read the author's report until step 4. Work in the
order given, and give the command and its output, or the file and line, for
every answer. "Looks good" is not an answer.

1. **Read only `core` and the contract test.** For each public function, write
   what you expect it to do in one or two sentences. Note where you had to
   guess. A guess is a finding.
2. **Now read `impl`.** Compare it with what you wrote. Each difference is a
   finding: the code, the docstring or the name is wrong.
3. **Run the checks yourself:** `npm run -s lint:bricks`, `npm run -s lint:re-frame-names`,
   `npm run -s lint:clj`, `node scripts/brick-uses.mjs` with the names of
   the old namespaces (it must say that nothing matches), `clojure -M:cljstyle
   check` on the changed files, `git grep` for the old namespace in the whole
   repository, then the unit tests.
4. **Compare behaviour with before.** Read the old code with `git show
   BASE:path`, and list each case where old and new differ: nil, an empty
   list, an unknown name, the order of results. Compare with the report. A
   difference it does not mention is a finding.
5. **Try to fool the contract.** Make three changes in `impl` that the author
   did not try, each breaking a promise. Look first at the half that mirrors
   another (redo beside undo), at "leaves X alone", and at the start with an
   empty map. Run the tests. A change that no test
   notices is a finding. Restore, and show that `git status` is clean.
6. **Ask what does not belong.** Do two functions differ only in the file they
   are in? Could one function of `core` go because another covers it? Does `core` show how things are stored? Does a
   caller still do the brick's work? Does any docstring say how, not what? Is
   the same rule also somewhere else? Search for it by its words and by its
   values, and say what you searched for.

For each finding: file and line, what is wrong, what happens because of it, the
smallest fix, and **blocks** or **should fix**. Leave out what is only taste.

End with `CLEAN`, or `NOT CLEAN` and the number of findings of each kind, and
with one line: what in the instructions would have prevented each finding?

## Learned from earlier reviews

| Missed by a review | Look for |
|---|---|
| Functions of `core` that only pass on to a function of the same name in `impl` | Step 6: is `impl` needed at all in a small library? |
| Two fields of a record swapped, and the tests passed: the test data used one value for both | Step 5: swap two fields. Look for expected values that are the same or empty. |
| Tests that start from an empty app state only | Step 5: let a command throw away everything else in the app state |
| A comment about a library that came along with moved code and was wrong | Check it in the source of the library |
