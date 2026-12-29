# Engineering principles

These come from bugs this project has had. For each bug we ask what in the
design made it hard to see; the answers that kept coming back are below. Use
them when writing code and when reviewing it. Security rules are in
[SECURITY.md](../SECURITY.md), visual ones in
[ATHENS_DESIGN_LANGUAGE.md](../ATHENS_DESIGN_LANGUAGE.md).

0. **Code does what a plain reading says.** Every bug is a place where it did
   not, so every bug is a design miss as well. Change the code until the two
   match; a comment explaining the surprise does not count.
   *Bugs: an event named close-item also opened the sidebar; an editor took new
   key handlers and went on using the first ones.*

   **Each behaviour is defined once, in one place that owns it**, and the folder
   names lead a new reader there. When two places decide the same thing, or a
   caller has to bend a neighbouring function to its need, an abstraction is
   missing.
   *Bug: nothing owned "is the sidebar open", so the button, the drawer and the
   delete action each had their own answer.*

1. **One event means one result.** The browser, the server and a replay of the
   log each apply an event for themselves. Whatever applying it depends on has
   to be in the event: no clock, no random number.
   *Bug: a new page got one id in the browser and another on the server, so
   reloading its address showed "not found".*

2. **An event happens completely or not at all**, and the sender always learns
   which. Work that follows an event cannot turn it into a rejection.
   *Bug: a change that failed halfway stayed half applied.*

3. **A name that does not exist is an error.** Where a library ignores an
   unknown name, a script checks the names.
   *Bugs: shortcuts sent events nobody handled; error text used a color the
   theme does not have; a renamed CSS class switched off the guard against
   dropping a block into itself.*

4. **Missing is not the same as allowed.** A guard that cannot find what it
   checks refuses.
   *Bug: editing a deleted block quietly created an orphan.*

5. **Check the value you will use.** Not a copy, an earlier version, or a
   relative of it.
   *Bug: the move guard looked at the new parent's ancestors but not at the new
   parent, so a block could become its own parent and vanish.*

6. **State follows the browser, not the other way round.** Focus, scroll and
   the keyboard already have an owner. Listen to it.
   *Bug: the query sentence moved focus on a timer and lost it when someone
   typed quickly.*

7. **Never lose what someone typed without saying so.** If it cannot be saved,
   offer the text back.

8. **A test counts once it has been seen to fail.** Undo the fix, watch the
   test fail, put the fix back. The same goes for lint rules.

9. **No baselines.** A check starts with no exceptions: fix what it finds. A
   permanent exception names its reason next to the code.

10. **Use the standard tool the standard way.** Take the stock generator, its
    layout and its names. Someone who knows the tool should find everything
    where they expect it.

11. **A part is given the values that it needs**, and never something larger that it
    has to look them up in. Whoever hands over a changed copy of the larger thing has
    to know how each reader treats it. The first of a kind goes through the same door
    as the others, so that its tests speak for them too.
    *Bug: to open a second graph, the settings of the server were copied with another
    ledger in them. Starting that copy loaded the settings again, and the second graph
    opened the ledger of the first.*

12. **Remove what is not used**, and first ask what it was for. Something that
    nothing reaches may be unfinished, not dead.
