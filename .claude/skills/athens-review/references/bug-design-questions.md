# Design questions for every bug

Every bug is a design miss: a plain reading of the code did not match what it
does. Surprising code is poorly written code. So each bug is two findings, the
bug and the surprise. Answer these for each one, from the code, before
proposing a fix. Bugs noticed in passing count too.

0. **What does a plain reading say, and what happens instead?** The fix is done
   when the two match, not when the symptom is gone.

   Then: **who owns this behaviour?** Name the one place. If there are two, or
   none, or a reader could not find it from the folder names, that is the design
   fault. Name the abstraction that was missing.
1. **What rule was broken?** One sentence. Where does the code state it? If
   nowhere, that is part of the finding.
2. **What made the wrong code look right?** A misleading name, a discarded
   result, two similar values in scope, a sentinel that looks like data.
3. **Why did nothing fail?** Name the layer that should have stopped it (type,
   schema, resolver, lint, test) and why it stayed silent.
4. **What hid the symptom?** A swallowed error, a "rejected" reply after the
   change was made, a reload that repairs state.
5. **Where else does the same shape occur?** Search for it. List the places.
6. **What design makes this class impossible, or loud?** Prefer, in order: the
   wrong state cannot be expressed; one place enforces the rule; a
   deterministic check finds it; a test covers it.

Report the bug fix and the design fix separately, each with its own test. Do
not hide a refactor inside a bug fix. "The design was sound" is not an answer.
A comment that explains a surprise is not a fix for it.

## Causes seen in this repository

| Cause | Bugs it hid | Design fix |
|---|---|---|
| Checking an edit and applying it are one step (`resolve-transact!`) | Rejected edit stayed on screen; composite edit half applied; edit logged before it was known to be valid | A pure `apply-event` returning a new graph or an error, shared by server, client and replay |
| Missing is treated as valid: absent things get a stand-in value or are created on write | Socket with no account passed the gate as `"<unknown>"`; presence update registered it; saving a deleted block creates one with no parent | Lookups return nil; each op states what must exist, checked in one place |
| Names are not checked across a boundary, and an unknown name does nothing | Event registered under one name and dispatched under another; error colours that are not theme tokens; `:on-drag-stop`; CSS selectors that match nothing | A check comparing names used with names defined |
| The value that was checked is not the value that is used | Broadcast sends the client's event, not the one stamped with the author; a rule applied to the outer op misses ops nested inside | Build the trusted value once at the edge and pass only that on |
| A check that has never been seen to fail | Sideways-scroll test measuring the wrong element; `(is x y)` assertions; a spec file whose name is never matched | Break the code on purpose once for every new check |
| Two sides hold different versions of one contract, and the receiver drops what it does not know | Client error reports longer than the server's limit; a menu given an element where it takes a component; padding passed to framer through `as={motion.main}`, which Chakra never forwards, so the page did not make way for the sidebar | One shared definition; a lint rule against the form that is dropped; a test that measures the result, not the prop |
| State outlives the place it was made for | A test left the sidebar open on the account all tests share, and later tests failed; a width saved on a desktop left a phone's drawer 130px wide | Every test sets its starting state and never relies on another's cleanup; saved sizes apply only to the layout they came from |
| Ownership is guessed from a name | Scripts that ended every process with a matching name, other people's builds included | Keep the id of what was started, and act on that |
| One user action is several queued steps, and nothing states that keys can arrive between them | A key pressed right after choosing a type, or after Enter, went to the old editor; the new editor's late focus request took focus from the slot | One function that edits, renders and moves focus before the key handler returns; a test that presses both keys in one browser task |
| A command named "create" also changes what is there | Making a page for an impossible day renamed the page of a real day, found by the same uid | Create refuses when the target exists; renaming is its own command |
| One file holds several responsibilities, so unrelated changes conflict | Taking one side of a merge conflict in the file of the remote events, to rename an undo function, dropped the offline sync work | One file per responsibility. Resolve a conflict by hunk and never by file, and run the tests of both branches after the merge |
| Two parts are tested alone and never together | The image was built and the chart was rendered, but nothing started the image as the chart's user, and the server crashed at its first install | A CI job that installs the chart with the image just built |
| A test repeats a value that a tool changes | The chart test expected version 2 and would have failed after the bump to 3 | Assert the shape of the value, or read it from where the tool writes it |
| A name promises more than the code gives | `now-ms` on the server returned the part of the current second, so a measured time could be negative; the parser had its own copy of the same mistake | One clock with a docstring that says what a reading means, and a test that measures longer than the unit that wraps |
| A macro expands to code that needs its caller's requires | `log-time` used an alias its own file did not define, so it compiled only where the caller had required logging under the same alias | Expand to one call of a function in the macro's own namespace |
| A size is read back from the screen to answer a question about content | Rows of text were counted from the box height, so padding added for touch counted as a row and arrow keys no longer left a block | Subtract what is not content, in one named function |
| A control exists for one input method only | "Resolve" showed on hover, so on a phone it was invisible, could be tapped, and covered the button beside it | Every hover style has a touch counterpart, and the spec runs with touch |
| Focus arrives later than the next key | Tab asked for focus on a later frame, and letters typed in between were lost or went to the old field | Render and focus inside the key's own handler; test by typing with no wait |
| A test passes because the app loses input | A spec pressed Enter where Tab was meant, and passed only while the following letters went nowhere | Assert where every typed text ends up |
| A part asks about the window when the answer depends on its own room | The pages table chose its columns by window width, so with a sidebar open on a tablet it ran past its box | A container query; a test at a wide window with little room |
| A person carries a value between two parts, and nobody tested that step | The printed command ended without a line break, so the shell prompt was copied with the setup token, and the server only said "invalid" | Do the documented steps by hand once, as a stranger would; accept surrounding space; say in the error what usually goes wrong |
| Several copies of one setup, one of them fixed | Three lists each set up drag sensors; the touch fix reached one | One shared hook; search for copies before calling a bug fixed |
| Content is cut off without a scrollbar | A property's value had no width on a phone, and `overflow: hidden` hid it from the check for sideways scroll | Measure clipping (`scrollWidth` against `clientWidth`) of boxes that hide overflow |
| Handling an event late acts on what is there now, not on what the event was about | "Stop editing" took focus from whichever element had it by then, so a field clicked to leave a block lost its focus | Name the thing to act on, and act only on that; test by clicking and pressing the next key at once |
| Install scripts and patches change a package without a trace in the version | A patched package built, and the same version from the registry did not | No patches where a compiler setting or a newer version does the job |
| The browser acts on its own, and no line of ours says so | Firefox gave a closed drawer's scroll position to the next one; Chrome scrolled to the focused field when a drag cleared the selection | Log native events and positions frame by frame before reading code; state the browser rule in a comment at the one place that answers it |
| Mouse and touch differ in a side effect nobody named | A mouse press takes focus out of a field and a finger's does not, so drags moved the page on phones only | One place that starts the gesture, and gives both inputs the same effects |
| A nil first child is read as "no props", and everything after it is mounted again without a word | Opening a comment panel on a zoomed block rebuilt every child block; a composer lost its focus | `lint:hiccup-props`; one component for a thing before and after it is saved |
| Each call site hides a control until hover in its own way | The notification's Archive button was invisible on a phone and still took taps | One layer style, `revealOnHover`, that also says what a finger gets |
| Two buttons share a copied name, and the tests work around it with `.last()` | "Close" meant both open and remove in the right sidebar | Treat `.last()` or `.nth()` on a named button as a finding about the name |
| A docstring promises what the code around it never did | `wrap-no-cache` said an unchanged file is answered cheaply, but nothing answered 304, so every visit downloaded 6.7 MB again | A test for each promise in a docstring; measure on a slow connection, not on localhost |
| A field saves whatever text it holds, and the reader expects a number | Clearing "Local depth" made a loop count down from an empty text past zero, and the tab froze | One component for a kind of setting, which saves only values that are valid |
| A test covers one of the two ways its name promises | "Round-trips over transit and JSON" wrote only over transit, and the API refused every write in JSON | Read a test's name as a list of promises, and find the line for each |
| A test relies on what other tests never do | "Nothing this suite ever creates" held until a comment test was added | A test makes the state it asserts on, also for an absence |
| A theme override lists parts, and the library merges the list by position | Naming two parts of the picker removed the styles of its outer part, and every field lost its padding | An override states only what differs; `lint:chakra-v2-props` refuses a `slots` list in the theme |
| One option sets several styles, and only some are set back for the other screen size | `size: full` below `md` also took the search dialog's margin and round corners from `md` up | Keep the wide value as the option, and write the phone's differences beside it with `mdDown` |
| Space is kept for something on pages that never show it | The page list kept 320px for comments and hid its date columns for lack of room | Ask in one function whether the thing can appear here, and use that answer for the space too |
| A test picks a size at which the bug does not show | The page list was tested at 1700px, wider than the desktop screenshots | Test the sizes people use, and run the screenshot suite for every change to styles or layout |
| Cleanup runs after a failure and fails too, and its error is the one shown | A screenshot test said the text field had no focus; the menu had never opened | Report the first error: catch it, clean up quietly, throw it again |
| Two owners write the same browser history entry, each in its own time | Search took its entry back after the new page had opened, and a reload showed the old page | One function, `leavePage`, says when the history can take a page; the test makes the browser slow on purpose |
| A check asks "newer than" where it means "the same as" | After going back to an older release, browsers kept the newer client | Compare for equality; test the value on both sides |
| One rule is applied in three filters and its exception in one | The local graph of a daily note was empty when the graph leaves daily notes out | Give the exception a name (`root?`) and use it in every filter |
| Saving a draft and moving a block are two events | One undo after Tab took back the move and left the text | An edit that carries the draft is one event; test undo for each command, not for one |
| A parameter is passed through every layer and never read | `navigation-uid` made four functions look as if they moved the cursor somewhere else | Delete what nobody reads; an unused argument is a finding |
| A comment points at another place for the reason | Fourteen comments said "see" a constant that was gone | Say the reason where it applies, in one line, or give it a check |
| A test does two slow things under one time limit | The graph settled, and the reload had no time left | One promise a test; the time limit belongs to the file whose page is slow |
| A test works by position on data that other tests add to | "Left of the leftmost dot" was off the canvas once the graph was large | Look for a place that has what the test needs, and say so when there is none |
| A list of accepted exceptions stays after the last one is fixed | An empty allowlist still had code to read, update and explain it | Remove the mechanism with its last entry |
| A key's handler moves the focus and lets the browser act on the key too | Backspace joined two blocks, and the browser then deleted a letter at the join | Whoever moves the editor inside a key cancels the key; say so where the commands are documented |
| A test sends keys the browser ignores | Script-made key events have no action of their own, so the lost letter could not show | Use real key presses; a helper that cannot must do what the browser would |
| A function reads the whole app state in a view | The bell was drawn again, and read every notification again, at each cursor move of anyone | Read by subscription; test that a view stays still when something else changes |
| One "close" rule serves two meanings | A composer that a send replaced looked like one that was left, so a fix for the first broke the second | Ask whether this composer was left, not whether a thread exists |
| Leaving a page has an owner, and an older caller goes around it | "Delete Page" in the drawer only closed the drawer | When a rule gets an owner, search for every old way of doing it |
| A list is right only for the block it started from | A mention check named a block that the join had removed | Name the block that holds the text afterwards |
| A name covers half of a rule | `unindent-blocked?` left out the embed, so three callers added it by hand | One function gives the whole answer: `unindent-parent` |
| The guide tells people to do what the change removes | The checklist asked for a timer around every focus, the cause of the lost keys | Search the guides for the old way in the same change |
| What was open is remembered by whoever happens to be drawn | A resolved thread came back open only while the composer's flag stayed set, and closed once the flag was right | Keep the state with the parent that outlives the part, here the panel of threads |
| A test waits on another site | An embedded video or map loaded the real site, so a run depended on the network | Tests refuse every request to another host |
| A decision lives in a plan that readers do not have | The phone's bars looked like a breach of the rule against phone-only controls | Put the decision and its reason in the ADR that states the rule |
| A list says "each" and nobody counted | The list of keyboard actions left out seven, so a reviewer saw no gap | Compare the list with its source, here the shortcuts in the help dialog |
| A save writes what the editor holds, changed or not | An autosave just after Undo wrote the old text back, and the Undo was gone | An editor saves only what differs from the text it was given |
| The guard is in the wrong place | The save was skipped when it equalled the graph of now, which the undo had just changed | Compare a draft with what it started from, not with what is there now |
| A tool for developers runs in every test | Pages "froze" for a minute, and each time a limit was raised or a video was blamed | When a page does not answer, pause it and read the stack before giving a cause |
| A check reads one of two languages | The hover check matched JSX only and was silent for ClojureScript | Break the rule once in each language and see the check fail |
| A new rule sits where history is replayed too | An event the old server had accepted was refused at the next start, and the notes written after it were gone | Judge an event once, when it is made; replay applies what was accepted |
| Two owners put the caret back | Tab kept the selection, and then the second owner set a caret from one number | One owner; the other says nothing about the caret |
| A condition says what happened, not what it means | Anyone's comment scrolled the page back to a composer that had been scrolled away from | Ask what the rule protects: a composer that was in view |
| A test writes the markup that the code expects | The rule for an embed's first block never held in the app: it compared an embed's uid with a plain one, and the unit test had made up the embed's uid | Take test markup from what the app draws, and cover the rule once in a browser |
| A comment promises the default value and the code copies it | "From `md` up they give the recipe's own values" stood over a width that was not the recipe's, and two desktop dialogs became narrower | Leave the default out: write only what differs, under `mdDown` |
| Each caller has to remember a second step | A recent page opened behind the search that covered the screen; a link in a notification did the same | Put the step in the one place that all callers go through |
| Text points at a document without naming it | Plans were deleted, and seven comments still said "see the plan"; a search for the file names found none | State the fact in the comment; when a document goes, also search for "the plan" and "see the" |
| Two things hang on one call, and only one of them is visible in its name | Skipping a history entry for the page that is open also skipped the event that puts the caret in it | Before skipping a call, list what follows from it; compare pages, not address text |
| A prediction stands in for the result | The menus worked out the query from the key that was about to be typed; on-screen keyboards do not name their keys, and tests typed with real ones | Read the state after the change; test touch input the way a phone sends it |
| One step does a second job by accident | Moving the caret to a new page was also all that ended editing on the old one; phones skipped the move | Say in the code what ends a state, not only what starts it |
| Shared state without an end | Text kept for an editor that moves was given to one that opened much later | Drop hand-over state in the same turn that sets it |
| A rule tests something that usually goes with what it means | "A page just made" was tested as "a page with the edited block in it", which every parent page is too | Let the code that knows the fact state it; do not infer it elsewhere |
| Something with no visible edge takes the pointer | The clear toolbar lay over the breadcrumb, and most taps on it did nothing; a screenshot shows nothing wrong | Let clear areas pass the pointer on; tap things in tests at their centre, with no force |
| A button is off while its key works | Undo on the editing bar counted saved edits; the command also takes back unsaved text | A command that is not always possible has its `can-…?` beside it, and every button asks that |
| A docstring gives a rule for a whole namespace, and callers prepare the argument first | Three functions of `athens.editing` took another uid than the docstring said | Convert inside the function, and test it with the awkward form |
| State outside the app is read while a change to it is pending | Closing two overlays in a row went back two pages: the first entry was still there | Every place that reads it checks for the pending change; test two in a row |
| A rule is guessed from the data that is there | Undo sent the draft of a comment to everyone: a saved text was taken to mean that the editor saves by itself | Whoever makes the editor says how it saves |
| One shared thing stands for several | All open overlays shared one history entry, so Back had to add another, which Chrome may skip | One for each, made and removed with its owner |
| A wait has a fixed length, and what it waits for depends on the browser | The caret of a page made from search was given ten frames, and the page can open later | Act on the event that says it is there |
| A rule has an exception that the reader has to know | "Open in main view" on a phone changed the page behind the drawer: that one drawer stayed open | Ask whether the exception earns its place; here nobody needed it |
| A function that does something is used where a value is expected | `{:fx (util/toast …)}` handed the id of the toast to re-frame as effects | What an event handler returns is data: register an effect |
| The same job is done by key and by text | An on-screen keyboard left half of `[]` behind: deleting the pair still went by the key | Look for every other job that goes by the key when one of them moves to the text |
| Callers ask a question before they call, each in its own way | A link to the open page added a history entry when the page was open by its other address | The function that acts asks, once |
| Two calls belong together, and each caller has to make both | Text picked from a menu was not saved: the text had changed, and nobody had asked for a save | One function that does both |
| One call stands for two steps, and half of it can be impossible | Deleting the first page from the drawer left a dead Back: one jump of two was out of range | One step at a time |
| A registry has room for one, and there can be two | A block open in the drawer and on the page has two editors: when one left, the other was forgotten until it rendered again | Whoever leaves takes out only itself |
| A sort by a text that is not in order: month, day, year | The daily notes stopped at December 31 in January: the days were sorted as text | Keep the order that things are added in, or sort by the date |
| One lookup answers "which one should act?" and "which one is mine?" | A block open in two places wrote a change into the other copy's textarea, and the next key there saved the old text | A component keeps hold of its own element |
| A button borrows a key that means two things | "Hide keyboard" sent Escape, which saves a block and gives up an edited comment | The button does what its label says |
| "Unsaved" is worked out from what was last drawn | Two changes of a block arrived between two renders, and an editor whose text was saved took itself for unsaved and wrote it over the newer one | Remember what was saved until it is drawn, in a function without a view, with a test for each case |
| "The value changed" stands in for "the person decided" | Enter on a choice that was filled already did nothing | A callback for each |
| A state of the screen is read before the screen has it | A second undo before the first was drawn saved the undone text again | What changes the graph for a key draws before it ends |
| A test taps like no person would | A tap on a panel that still slid in was retried under the toolbar, one frame after a scroll | Wait until what is tapped stands still |
| A wait keeps what it counted the last time | A graph test tapped before the zoom was drawn | A wait starts from nothing each time |
| A script names a tool that one machine has | A release stopped on GitHub, while the check passed here | Tools come from `deps.edn` or `package.json` |
| A lock that only an event from outside opens | After a link in an embedded page was followed, no link of Athens worked | Ask for the state that is wanted, by name, not for a number of steps |
| A reader takes the newest number of the store for its own | A client that joined was told of an event that its graph did not have | Each view of a log holds its own position |
| A test passes with the bug in place | The first test for an embedded page never added a history entry | Run a new test against the old code before trusting it |
| Escaping knows one of the two passes that read the text | A block with `\u0027` in it made the log unreadable, and Athens could not start | Round-trip generated text of the characters that are special to every reader |
| "Not empty" stands in for "complete" | An import that stopped halfway left a graph that Athens would serve | The last step of making a thing is what makes it exist |
| "Open" also makes | A save with a misspelt ledger wrote an empty file over a good backup | Reading never creates |
| A rule first shows in the code that relies on it | A shortcut to a page that is gone made a page without a uid, and only the import found it | Check it where the thing is made |
| Code catches up only when it hits a conflict | The graph stayed behind the log until an edit happened to clash | Ask where the log is at the start of every step |
| A responsive `size` leaves out what only one size sets | Settings stuck to the top edge on a desktop | Keep one size, and put what differs on a phone in one place |
| A check cannot run when the thing it checks is broken | The CI file did not parse, so CI said nothing | Lint workflows in a workflow of their own |
| Instructions name one file of a live database | The upgrade steps left out the newest edits | Try written steps on a running system, with a count at the start and the end |
| A local file became a network call inside a row of side effects | A client that connected while Fluree was away waited for ever | When a dependency moves away, look at every caller for "it cannot fail" |
| A rule about what may be stored is applied on reading | An import would have written password hashes to Fluree | Check on the way in |
| "Abandoned" and "in progress" look the same | A server that started during an import deleted it | Only the one who starts over may delete |
| An exception carries the object it failed in, with its configuration | A start without Fluree printed every secret | Give a component only the settings it needs, and test the failed start |
| A repair runs beside the one way to change the graph | Links that a restart added were missing in Fluree | One way in; a repair goes through it or does not exist |
| A finished step and the whole look the same from outside | A first start that was cut off could not be repeated | Make each step safe to do again, and stop it after each write in a test |
| A filter says nothing about what it drops | A good copy looked like a bad one | Count what is left out |
| A copy is known by the id of its last event, and an import keeps those ids | The snapshot of the old version was used for the new log | Name the whole thing that a copy is of |
| A walk over input from outside expects the shape that the next step checks | One message with a block under itself stopped all edits | A walk over input has an end of its own |
| What is stored is checked for some values only | An odd keyword would have made the log unreadable | Read back what is about to be written, all of it |
| A library's message quotes a secret | A token with a line end was printed | Check a secret before a library sees it |
| Two answers, yes and no, for three outcomes | An edit that was saved was reported as not saved | Give "not known" an outcome of its own, and say what the caller does then |
| One question, "is it saved?", is decided in three places | The fix for the row above held for the first try only | One rule in one place: no answer means not known. Test with the outage still going on |
| A field that errors happen to have stands for "ours" | A failed start did not say why | Ask where it was thrown |
| A log line picks sections of the configuration | The metrics token was in the log | Name the values to show |
| A status is read without asking which request it answers | A busy server counted as "no", and so did a refused question after an edit | Only what is about the change itself, "too large", is a no. Take every other failure as "not known" |
| A limit is checked on sending, not on accepting | An edit over 1 MB was saved and never shown to others | Check that a change can reach everyone before it is saved |
| A rule about secrets is a comment at one of the places it holds for | Fluree's address was logged, with a password if it had one | Do not log addresses at all |
| "Done" looks at what has begun, not at what waits | A test reloaded the page before an edit was sent | Count the queue as work that is left |
| Each review adds one more status to a list | Fluree says "bad request" when its disk is full, and edits were thrown away | List what is certain, and let all the rest be the safe case |
| "Connected" stands for "all is well" | While Fluree was away nothing said that edits were not saved | Name the state the user cares about: every edit is saved |
| A shared style and its users set the same property, and a merge keeps one of them whole | Search became narrow on a desktop when the phone style got a width | After a change to something shared, run the screenshots of all its users |
| A library's default leaves things out and says nothing | `d/pull` stops at 1000 values: long pages lost their order, and deleting one left blocks behind | Wrap it once with the default you want, and let the linter refuse the bare one |
| A step that was quick under a lock became a slow one | Someone who left while waiting for it was "online" until the next restart | Check again, after the wait, what was true before it |
| One error stands for two situations | An older database that was put back made every edit look like a conflict, and rejected it | Give each situation its own answer, and test the one that "cannot happen" |
| A limit hid that the code behind it cannot take more | Once pages of any size were read whole, deleting one with 2600 blocks overflowed the stack | When you lift a limit, test everything behind it at ten times the old size |
| An `Error` is not an `Exception` | A stack overflow was not caught, and the person got no answer at all | Turn it into the failure that callers handle, in the one place where it can happen |
| Two ways to send, and only one looks at the result | An edit made offline that is too large kept "No connection" up for ever | One function decides what happens to an edit that can never be sent |
| A safe message is dropped by a rule for unsafe ones | Fluree refused every write, and the log did not say why | Keep the rule for what libraries say. Log what we wrote ourselves |
| A value about one thing is reported by one of the places that change it | The size of the graph read 0 from every start to the first edit | Report it where the thing lives, whenever it changes |
| A query is quick for now and slow for the past | A page as it was took 21 seconds from the middle of the history, and half a second at the end | Time a query on history at an old point and on a large page. Name the property that you ask Fluree for |
| Data that is finished goes through the code for changes | The browser took half a minute to open a graph of 100,000 blocks, most of it checking facts that the server had checked | Load what is complete as a whole. Use the code for edits for edits |
| A step is worked out from a state that it never saw | Undoing an edit of several moves lost blocks: each step was undone with the places from before the whole edit. A comment said that some combinations would not work | Give each step the state it acted on. Test undo with random edits, not chosen ones: do and undo must give back the same |
| What is not on the old page is taken to be written since | Restoring a page deleted a block that had moved there from another page | "Not here" has more than one cause. Name them, and when in doubt keep what a person wrote |
| A thing is held by its name, though the record has its uid as well | After a rename, restoring the old page wrote over a new page with the same name | Hold on to a thing by its uid. A name is for showing and for the address |
| Test data that is too tidy | Random edits never linked to a block that existed, so undo could lose such links and every test passed | Let random data use each feature that the code under test has a rule for |
| A rule that looks minimal and is not | Restoring one moved block moved 1000 others | Test the number of operations, not only the result |
| The same work is done again to be sure | Each step applied a change to the graph three times, and worked out all graphs before it | Hand on the result of the first time. Work out only what is asked for |
| Two functions for one thing, "sort all that is below", and the one for properties left out | Blocks below a property came back in the order in which they were made. The test compared both sides with the same function, so it agreed with itself | Let a test ask in another way than the code under test does |
| An undo writes a whole text to repair one link in it | Undoing a deletion threw away what someone else had written there since, or failed when that block was gone | Before you write back an old value, check that the current one is still what you left |
| "Not known" is treated as one of the known cases | Blocks without a creation time were taken to be new, and a restore deleted them | Give "not known" its own answer, the one that loses nothing |
| A record of the past names things as they were called then | Restoring a page made a renamed page again under its old name | Decide which name a view of the past uses. Here: the one that leads somewhere now |
| "Changed" is worked out from every fact, also those nobody sees | Closing a block or writing a comment made a version that looked the same as the one before | List what counts, not what does not |
| A button repeats a general command | "Undo" on the message about a restore undid whatever came last | Give the button the id of what it is about |
| A database is trusted to answer about the past as it does about now | Fluree left out facts when nothing of their kind existed any more as it made its index: one answer in fifty on a small graph, only sometimes | Test each kind of question against a simple model, with little data and with much. Find the cause before you add a cure: the first cure worked by luck |
| A random test prints a seed that does not repeat it | The ids came from another source of chance | Take all chance in a test from the one seed |
| A guard sits inside the thing that can fail | Reading a broken body failed outside every error handler, and the web server logged the whole request with its token | Put the last handler around everything. Never log the data of an error that you do not know |
| Access is checked for each field that is sent | A request without any field was checked for nothing, and answered with the account of an admin | Check who may use a route before you look at what is asked |
| A rule is applied where it was reported, not where it holds | Undo kept what others wrote in a block with a link, and still overwrote it in all other cases | Ask which other cases have the same rule, and test each |
| A place in a list is read from what is shown | Pages were shown without their uid, so a list with pages in it had a cursor that led nowhere | Let the code that makes a cursor refuse one that it could not read |
| A list is tested empty only | Every route answered `[]`, and none was read to its end | Read each kind of list to its end with a limit of 1 |
| One exception turns a rule off for all | One name that was used twice kept all other names old. The model in the test had the same rule, so it agreed | Leave out only the exception. Say the expected text in words, not with the code again |
| A limit without a measurement | 10,000 operations were allowed, and 2,000 stopped everyone's writing for 48 seconds | Measure the most that a limit allows |
| A client does what the server should | Our client made the page that a link leads to. Other clients got a dead link | What must hold for the graph belongs to the server |
| One rule is written once for each kind of input | Undo had thirteen reversals, one for each operation. Each forgot something else: properties, order, texts written since | Look for the one rule over the result (here: before, after and now), and test it with random input of every kind |
| Something is worked out in one step and applied in a later one | A second quick undo was worked out for the graph from before the first. Blind overwriting hid it | Decide and apply in one step, or check again when it is applied |
| A number is used as a position, but also has gaps | A deleted page left a gap in the numbers of the shortcuts. The next change put them in another order, and dragging moved another shortcut | Let nobody count with it. The order is a key now, which only sorts |
| A limit counts what is sent, not what it causes | One operation with 10,000 links made 10,000 pages in one go | Count the work, after everything is added |
| One request is made as several writes | A role was changed, then the name in the same request was refused | One function with one transaction for one request |
| What is not understood is left out | A filter with a typing error answered with everything | Refuse names that are not known |
| A value is made safe by its caller and by the function that uses it | Titles were escaped twice, so mentions of names with special signs were never found | Escape in the one place that builds the pattern, and test with special signs |
| An action takes the thing on screen, not the thing meant | "Link" on one mention also took its neighbours off the list | Give the action the uids that it is for |
| A value that others work out is part of the data | Paste and "where is this block" added one to the number of a block. A block without a number, such as the value of a property, made paste fail | Ask for the neighbour, not for a number |
| A copy of the past is kept, and the past can still change | Undo kept the graph from before an edit. When the server put someone else's edit first, their text looked like a part of ours, and undo took it away | Whoever changes the order renews what was made from it, and random tests have both orders |
| Stored data does not say which rules made it | A graph with numbers for the order would have opened, and new blocks would have got texts | Write a format with the data, and refuse one that is not known |
| A check looks at the outermost layer only | A wrong name inside an operation was left out, and the text with it | Let the schema refuse what it does not have, at each level, and test the deepest one |
| One name for two questions, "may it go" and "was it changed" | Undo took away a new block that someone had moved, and a new page that someone had made a shortcut | One function that says whether something is as the edit left it, asked everywhere |
| A last branch that does nothing | The text of a deleted value was lost without a word when its property had another value | Each branch keeps the text or says that it does not |
| A text holds the names of other things | Undo wrote the old name of a page into a text, and an empty page with that name appeared | Work out names from ids when the text is written back |
| A pattern lists the cases that its writer thought of | "Link all" put links into other links, into addresses and into block refs | Match first everything that is to be left alone, and test each kind |
| A random test asks one question of the result | "Nobody lost text" passed while folds, values and names were overwritten | Compare all that there is to know of each thing, and break the code on purpose to see the test fail |
| An operation trusts that its target is of the right kind | A block operation with the id of a page gave the page a text, or deleted it | Check new operations in one place, apart from applying logged ones |
| Each control works out where the line is by itself | A checkbox sat 8 px above its text under a finger and 2 px below it with a mouse, and chips began at other edges | One part owns the measure and the place (`components/Row`, `components/Chip`). What it holds must not set its own height, offset or inset; a reviewer checks that |
| One grammar is written twice | "Link all" wrote into tags, addresses and code that the parser reads as such | Compare the two on random text, or take one from the other |
| Another thing stands in for an identity | Undo took away or renamed someone else's page that had the same title | Keep the uid through delete and undo, and find by title only what may be another thing |
| Two kinds of use are one set | Undo removed a page that was the name of a property, since the text that linked to it changed | Tag each use with its kind |
| The order of steps matters and nothing says so | Records of a deleted page with several tasks could not be applied | Order them where they are applied, and test many of one kind at once |
| A standard function does not do the same on both platforms | In a browser, `$$` in a deleted block became `$` where it was linked to, and the server kept `$$` | One function for it (`athens.lib.text.core/replace-text`), tested on both |
| A recursion looks like a loop | One very deep page took the graph view down for everyone | One loop for "all that is under this" (`common-db/eids-below`) |
| A hash is used as an identity | Two edits could get one author and time | Build the identity from the values |
| A name that does not follow the state | A button said "Show navigation" when it hides it, so a test could close the sidebar and wait for it | Name a control after what it does now |
| A guard promises an end, not a size | Undo wrote 9 MB in 79 s when 10 blocks of a deleted page all linked to each other | Give a limit to whatever can multiply, and test it with things that all link to each other |
| Two functions work out one text | Undo expected another text than the delete had written, so it did nothing | One function for the text (`common-db/text-without`), used by both |
| Each change is worked out from the text before all of them | A text with links to two blocks of one deleted page kept one link to nothing | Work out the new text of each block once, with all that goes |
| A rule is a comment on one case of a list | One of the patterns had a repeat without a limit, and a block of 6 KB made the search for mentions fail | A test that goes through the whole list with long texts |
| A choice hides in a list of facts | Bare addresses stood among what the parser reads as links, so a page called after one had no mentions | Keep apart what follows the grammar and what is our choice, and test the choice from both sides |
| A check looks at the graph from before the event | One event could give two pages the same uid, or make one thing both a block and a page | Check each step against what the steps before it did |
| Two answers to "who is this" | On a phone the saved sidebar covered the page after a reload, and without a connection the sidebar was empty and saved to a page called "@" | Take who the user is from the sign-in (`:auth/current-user`), and from the connection only who else is here |
| The order of steps matters and nothing says so | Undoing the rename of a page lost the links that titles have to it, since a link is made only to a page that is there | Put back first what others name (`undo/put-pages-back`), and have a title with a link in the random test |
| A name stands in for an account | After someone changed their name they could not edit their own comments | Compare the uid of the account, on both sides (`comments/mine?`), and keep the name for showing |
| A pattern stands in for a nested form | A query with braces in it ended at the first two that close | A rule of the grammar that calls itself |
| A limit on each level is no limit on the whole | Twelve braces side by side on each of three levels made the search for mentions fail for everyone | Multiply the limits, and test a text that is at all of them at once |
| A check has its own idea of what a step does | Undoing the delete of a page was refused, as the check did not know that a rename also changes the titles that name the page | Let the check look at the graph that the steps before it make (`resolver/check-shortcuts`), and not work out a second one |
| A limit for safety is below what people write | A query with three conditions side by side counted as plain text, so "Link all" wrote links into it | Count braces in code (`athens.lib.mentions.core/hide-braces`), which needs no limit, and test what people really write |
| All is worked out for a choice of one | Undoing a rename that 1,500 titles follow took 10 s | Look for the first that fits, and stop there |
| Two versions meet, and neither says which it is | A tab from before an upgrade went on writing without seeing what others wrote | Say the version in the first message, and refuse one that is not understood (`common-events/protocol`) |
| A check comes long before what it allows | An account that was taken away while its graph was sent went on receiving every edit | Ask again after it is on the list of those who can be closed, and before anything new is sent |
| A state ends, and what was started for it goes on | A page that was refused said "your changes are sent as soon as that works again" | End the older state where the new one starts, with a test that runs its timer |
| A value from the past is kept without its place in the log | Undo took back what someone else wrote while we were away | Keep the entry number that it is right for, and use it for no other |
| A value is made without what says its form | Each new client migrated its graph from the first version, which took 8 s | A function that makes a whole db gives it its version too, and a test times or counts the work |
| A place is described by something that others may renew | A page read in parts skipped 80 blocks, because a long paste gave the blocks beside it new keys for their order | Keep something that tells whether the thing moved or the keys were renewed |
| The way up is gone again for each thing | A link from every block of a deep page took 6 s | Remember what was visited, with a test on a deep page |
| `(sequence (mapcat f) ..)` looks lazy | One block of a page of 50,000 cost as much as all of them | `mapcat` without a transducer, or a transducer that is reduced until enough is there |
| A thing stands for the place where it was | Someone moved the block that was read last to the end of the page. The rest of the page was missed, and the answer looked like the end | Test each way in which others can write between two parts: add, move, remove, rename, and also what is above |
| One tab decides for all from what it knows itself | Logging out in one tab dropped the edits of another without asking, and that one still said that they were kept | Ask the place that all tabs share, and tell the others |
| "It worked" is what is said until something fails | A browser without storage promised to keep the changes | Say it only after it has worked |
| What is on the screen is compared with the graph | A tab in the background is not drawn, so its old text looked like a draft, and closing it wrote that over newer text | Draw first, or ask the editor whether anything was typed |
| Two places know the same grammar | A link was written into code, because one of them took two dollars before a space for the start of a formula | Compare the two on random texts, as the test that found it does |
| To ask again means to change a value | After a second lost connection nothing asked for what was missing, as the value was the same as before | Count each time that views have to look again |
| "The server says nothing new" is read as "it did the same" | An own edit that the server had already kept its text here, also when someone had changed it since | Compare what the edit did with what the server says, both ways |
| What is not here looks like what is not there | A mention for someone whose page was not here made a second list for their notifications, and the server refused the edit | Let the edit say what it reads, and wait for that |
| A number stands for what was counted | One block went and another came, so the count was what it was, and the page looked complete without the new one. Undo could lose it | Keep what a change adds by its uid. Let the random test ask in the way that the app does |
| Undo reads more than the edit does | A block that was deleted from a list of links came back at the wrong place, as those beside it were not here | Ask what undo reads, not only what the edit reads |
| An empty answer looks the same as one that is on its way | "All caught up" over notifications that had not loaded | Ask whether the answer is complete before saying that there is nothing |
| A limit counts what was found and not what is sent | Asked for 1 block, the server sent 50,000 | Test the limit with the largest thing that one result can bring along |
| The graph on the screen stands for that of the server | A page that was deleted here came back after a long time offline, as it was not found among those that had gone | Compare what the server says with the graph without the own edits |
| What is not in this part was taken for deleted | Someone moved a block to a page that was not here. The texts that link to it lost the link here, and an undo could write that loss for everyone | Give "gone" and "not here" different names, and ask of each reader which one it means |
| One action does two jobs, and one of them can fail | Without a connection a comment was lost, as it waited for the page of the person to notify | Let the first job end by itself, and keep the second until it can be done |
| Who gives up does not tell who waits | A card on a board could not be moved any more after one move without a connection | For each wait, test what the one who waits gets when it is given up |
| What loads looks like what someone does | On a phone the right sidebar opened by itself after a reload, as its items came later than the page | Count what was saved, not what is shown, and start when all of it is here |
| Each part of an answer is worked out from the start | A query over 40,000 blocks took the server 90 seconds, each of its 240 parts a new search and sort | Test a long answer to its end, not only its first part |
| What an edit reads is a list by hand, away from the edit | Restoring an old version took a block from a page that was not here, and an undo of a merge missed properties that both pages had | Put what an operation reads beside the operation, and compare it with the whole graph for random edits |
| Things that wait are all worked out from one graph | Two notifications for a person without an inbox each made one, and both were refused | Apply what waits one after another, each on the result of the one before, and forget one only when it was made |
| Nothing there and nothing known look the same | Two people started on one empty page, and the block of one of them disappeared there | Test the empty case by itself: a page with no blocks is here as a whole |
| All that is on the screen is drawn again for each part | A long list came in many parts, and got slower with each | Count how often a view draws for a long answer. Let parts wait until it is worth it |
| What was read before a wait is used after it | A template that came late put back the text from when it was picked, and what was typed since was gone | After a wait, read text and caret again, and test with something typed in between |
| A default stands for "not known yet" | While the page of a property loaded, its kind was "text", and a query on it said that nothing matched | Ask of each default whether it can also mean that the answer is not here |
| One of two ways to the same state does less | A graph of another log replaced the block in which someone typed, and unlike the other way did not remember its text | Put what both ways owe the person in one place, and test each way with an open editor |
| Who waits for something need not have asked for it | A query waited for the kind of a property that nothing asked for, and showed grey lines for ever | For each wait, name what asks. Test that a page without edits has no grey lines after a moment |
| The same call works at once, and does nothing later | A key in a list of links did nothing when the blocks beside it were still loading. The answer came in an event, and re-frame handles no other in it | Test what waits with an answer that comes the way it does in the app, and run a browser test on a slow connection |
| A block that is not here is taken for a deleted one | Dictation said that the block was gone, when the browser had not loaded it yet | In code that finds no block, ask: does the graph know that it is gone? Load it before the user is told |
| A build step runs in the emulator of another platform for no reason | `yarn install` crashed in the emulator for ARM, and a release had no image of the MCP server | For each `RUN` in an image for more platforms, ask whether its result depends on the platform. If not, run it on the machine that builds |
| A shortcut decides by less than the long way does | An own delete that the server confirmed left the bare id of a block that the browser had never loaded | For a check that lets the work be skipped, ask what the work does that the check does not look at |
| Something is right only in the usual order | Undo took the graph before an edit from the edits still waiting. An older one among them had been refused, and the news of that was lost, so undo brought its text back | For what is remembered with an edit, ask when it becomes wrong, and test that the answers come in another order |
