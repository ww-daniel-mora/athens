# Comments redesign

`comments.pen` is the review source; `comments-review.png` is its export.
Six canvases: block indicator, rail collapsed, rail expanded, resolved,
narrow/mobile, and dark.

## Why this exists

Comments shipped functional but structurally fragile. A prior design review
closed nine surface gaps (collapsed-thread previews, "1 comments" grammar,
motion, dead chrome). This redesign addresses what that pass could not: the
interaction model itself.

A thread was modelled as **a block that expands inside the document** rather
than **a conversation attached to it**. That single decision produced almost
every problem found in the audit — the reflowing slab of a panel, the global
hide-toggle that had to exist because the slab was intrusive, the total absence
of an at-a-glance indicator (there was nowhere quiet to put one), Enter-to-
submit and its one-line-only comments, the outline bullet rendering inside
comments, and the missing resolve lifecycle. Blocks do not resolve;
conversations do.

## The grammar

**Indicator and conversation are separate things.** A block carries a quiet,
permanent chip — avatar stack, count, and a single gold dot when something is
unresolved. It is always visible when threads exist, independent of any
toggle, and it reserves its own gutter so it can never disturb the prose
baseline. This replaces the old global "hide comments" gate, which could make
discussion completely invisible with no trace (and silently reset itself on
every reload, since it was never persisted).

**The conversation lives in a right margin rail, aligned to its block.** The
prose column keeps exactly the same measure whether the rail is open, closed,
or mid-expansion — verified across canvases 1–3. Cards are joined to their
chip by a hairline leader; when an expanded card displaces the ones below it,
the leader becomes an L rather than breaking. Only one thread is expanded at a
time, which is what keeps the rail readable and the collision pass cheap.

**The chip is contextual.** When a thread's card is visible in the rail, the
chip reduces to its avatar stack alone — the card already carries the count and
resolved state, and drawing both 40px apart on opposite ends of a leader line
was pure duplication. The full chip returns wherever there is no card: the
resting document, and narrow viewports.

**Resolve is the lifecycle verb, not delete.** Resolved threads desaturate,
drop the gold, collapse to a one-line summary, and gain Reopen; the rail
footer keeps them retrievable behind "N resolved · Show". Before this, deleting
was the only way to end a discussion, and it destroyed the record of it having
happened.

**A comment is speech, not a block.** No outline bullet, no block editor
chrome. Consecutive messages from one author drop their avatar and byline and
tighten their spacing, so a back-and-forth reads as a conversation.

**The composer is inviting and typeable.** Avatar, real placeholder, `⌘↵` to
send, `⇧↵` for a newline, `Esc` to cancel — a comment is no longer physically
limited to one line. The send button rests as a quiet ghost and only takes
solid emphasis once there is something to send; the conversation is the card's
focal point, never its send affordance. The modifier hint is dropped on touch,
where it is dead weight.

**Narrow viewports get the same object at a different density**, per the
design language's "one object, many densities": no rail, chip inline at the row
end, thread expanding full-width beneath its block, 44px targets.

## Colour

One accent. Gold appears only to mean *unresolved* — on the chip and on a
collapsed card's meta. Everything else, avatars included, is greyscale
separated by value. Dark mode lifts surfaces by value rather than by heavier
borders, and the gold is unchanged across themes.

## Deliberately not in this pass

**Text-span anchoring** (highlight a phrase, comment on that span) is where
Linear, Notion, Figma and Docs have all gone, and it is more precise than
block-level attachment. It is also a substantially larger change — parser and
renderer work, plus a real answer for what happens to an anchor when the text
beneath it is edited, which is the single most-cited failure mode of the
pattern. Block anchoring is the atomic unit an outliner already has, so this
pass keeps it and leaves span anchoring as its own decision.

## Status

Reviewed design; implementation follows in phases — thread state (shipped),
then rail and indicator, then composer and keyboard path, then craft cleanup.
The state matrix is executable in Storybook; the running app and Playwright remain
the behavioural proof.
