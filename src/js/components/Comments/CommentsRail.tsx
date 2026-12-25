import * as React from 'react';
import { createPortal } from 'react-dom';
import { Box } from '@chakra-ui/react';

export const RAIL_WIDTH = 320;
const GAP = 12;

const railNode = () => document.querySelector('.comments-rail') as HTMLElement | null;

const layoutRail = () => {
  const rail = railNode();
  if (!rail) return;
  // Nothing to place. Worth checking before anything else: the observers
  // below fire on every DOM mutation in the document, which includes
  // every keystroke in every block, and most pages carry no threads at
  // all.
  if (rail.children.length === 0) return;
  const scroller = rail.closest('.main-content') as HTMLElement | null;
  if (!scroller) return;

  const scrollerTop = scroller.getBoundingClientRect().top;
  const cards = Array.from(rail.children) as HTMLElement[];

  // Measure everything first, then write. Reading offsetHeight after
  // writing a transform on a previous card forces a reflow per card.
  const measured = cards.map((card) => {
    const uid = card.dataset.anchorUid;
    const anchor = uid
      ? scroller.querySelector(`.block-container[data-uid="${CSS.escape(uid)}"]`)
      : null;
    return {
      card,
      height: card.offsetHeight,
      // Document-relative, so it stays correct through scrolling.
      anchorTop: anchor
        ? anchor.getBoundingClientRect().top - scrollerTop + scroller.scrollTop
        : null,
    };
  });

  let previousBottom = -Infinity;
  measured
    .sort((a, b) => (a.anchorTop ?? Infinity) - (b.anchorTop ?? Infinity))
    .forEach(({ card, height, anchorTop }) => {
      if (anchorTop === null) {
        card.style.visibility = 'hidden';
        return;
      }
      // Where anchors sit closer together than their cards are tall, the
      // later card is pushed down rather than overlapping - the standard
      // Docs/Figma resolution. Cards displace each other; the document
      // never moves.
      const top = Math.max(anchorTop, previousBottom + GAP);
      // The leader is only honest while the card is actually level with
      // its block. Once a card has been pushed down to avoid an overlap
      // it no longer points at the row it belongs to, so it is dropped
      // rather than left aiming at the wrong prose.
      card.dataset.displaced = String(top > anchorTop + 1);
      // Explicit value, not '': the hidden default below comes from a
      // style prop, so clearing the inline style would fall back to it.
      card.style.visibility = 'visible';
      card.style.transform = `translateY(${top}px)`;
      previousBottom = top + height;
    });
};

// Coalesce to one layout per frame. The observers that drive this fire
// per mutation - typing a single character produces several - and
// layoutRail reads getBoundingClientRect, so running it per mutation
// forces a synchronous reflow on every keystroke in the document.
// Measured: this made keyboard-driven e2e flows roughly twice as slow
// with comments enabled.
let scheduled = false;
const scheduleLayout = () => {
  if (scheduled) return;
  scheduled = true;
  requestAnimationFrame(() => {
    scheduled = false;
    layoutRail();
  });
};

/**
 * The rail container: an empty, absolutely-positioned column in the
 * gutter that conversations are portalled into.
 *
 * It holds no cards of its own. Each thread is rendered by its own
 * block (see CommentsRailPortal) so that a conversation exists exactly
 * when the block it belongs to is on screen - the rail cannot enumerate
 * threads itself without either mounting every conversation in the graph
 * or inventing a registry of which blocks are currently rendered.
 */
export const CommentsRailRoot = () => {
  React.useLayoutEffect(() => {
    layoutRail();
    const rail = railNode();
    const scroller = rail?.closest('.main-content') as HTMLElement | null;
    if (!rail || !scroller) return;

    // Anything that moves a block or resizes a card invalidates the
    // alignment: typing, expanding a block or a thread, resizing the
    // window or the sidebar, and cards arriving/leaving via portal.
    const ro = new ResizeObserver(scheduleLayout);
    ro.observe(scroller);
    ro.observe(rail);

    // childList only, and deliberately NOT attributes: layoutRail writes
    // inline styles on these very nodes, so observing attributes here
    // would retrigger it on its own output forever.
    const mo = new MutationObserver(scheduleLayout);
    mo.observe(scroller, { childList: true, subtree: true, characterData: true });

    return () => { ro.disconnect(); mo.disconnect(); };
  }, []);

  return (
    <Box
      className="comments-rail"
      role="complementary"
      aria-label="Comments"
      position="absolute"
      top={0}
      right={0}
      width={`${RAIL_WIDTH}px`}
      height="100%"
      // Above block text (zIndex 2), which can run under the rail: without
      // this a long line takes the clicks meant for a thread's controls
      // (seen at 1138px). Why the gutter is not reserved in the first place
      // is ticket M3-5 of MOBILE_EXPERIENCE_PLAN.md.
      zIndex={3}
      pointerEvents="none"
      css={{ '& > *': { pointerEvents: 'auto' } }}
    />
  );
};

/**
 * Renders its children into the rail, aligned to the block identified by
 * anchorUid. Mounted by the block itself, so a conversation is present
 * precisely while its block is.
 */
export const CommentsRailPortal = ({ anchorUid, children }) => {
  const [rail, setRail] = React.useState<HTMLElement | null>(null);
  const cardRef = React.useRef<HTMLDivElement>(null);

  // The rail root may mount after this block does, so resolve it on the
  // first layout rather than assuming it is already there.
  React.useLayoutEffect(() => { setRail(railNode()); }, []);

  React.useLayoutEffect(() => {
    if (!rail) return;
    layoutRail();
    const card = cardRef.current;
    if (!card) return;
    const ro = new ResizeObserver(scheduleLayout);
    ro.observe(card);
    return () => { ro.disconnect(); scheduleLayout(); };
  }, [rail, children]);

  if (!rail) return null;

  return createPortal(
    <Box
      ref={cardRef}
      data-anchor-uid={anchorUid}
      position="absolute"
      top={0}
      left={0}
      width="100%"
      pr={3}
      // Positioned by layoutRail; hidden until then so the first paint
      // doesn't flash every card stacked at the top of the rail.
      visibility="hidden"
      // A hairline from the block's own comment chip across to the card,
      // so the pairing is visible rather than merely implied by vertical
      // position. Drawn only when the two are level - see layoutRail.
      css={{
        '&[data-displaced="false"]::before': {
          content: '""',
          position: 'absolute',
          left: '-16px',
          top: '15px',
          width: '16px',
          borderTop: '1px solid',
          borderColor: 'separator.divider',
        },
      }}
    >
      {children}
    </Box>,
    rail,
  );
};
