import * as React from 'react';
import { useToken } from '@chakra-ui/react';
import { motion } from 'framer-motion';

export interface TaskCreationFieldProps {
  // Whether this is the currently-active step in the /task madlibs
  // sequence - draws the dashed "you are here" outline agreed on in the
  // task-madlibs mockup.
  active?: boolean;
  // Only the Title step needs a deliberate width band (wide enough to type
  // a real title, capped so it doesn't run the whole row) - every other
  // step sizes itself off its own control (select/input/date picker).
  wide?: boolean;
  id?: string;
  children?: React.ReactNode;
}

// Ported out of athens.types.tasks.view/animated-field (ClojureScript),
// and rewritten a second time from a first TSX attempt that still used
// Chakra style props/`css={{}}` on a Box - confirmed live neither worked:
// the element's generated class only ever picked up `flex`/`cursor`, never
// minWidth/maxWidth/outline/outlineColor/outlineOffset/borderRadius/bg,
// regardless of which of Chakra's three style APIs supplied them. Chakra's
// token names (`"brand"`, `"interaction.surface"`, `"sm"`) also don't
// resolve to real CSS at all outside Chakra's own style-prop system - no
// `--chakra-colors-*`/`--chakra-radii-*` custom properties exist on this
// page (confirmed live), so a plain inline `style` can't reference them as
// `var(...)` either. useToken resolves the few real design tokens this
// needs to their raw values up front - the same escape hatch Container.tsx
// already uses for v3's removed useTheme() (see its own comment).
//
// Rewritten a THIRD time (2026-08-15) after that inline-style fix still
// clipped the outline's right edge - but only in Firefox, never reproduced
// in Chromium despite dozens of automated checks (see the athens-clojure
// skill for the debugging trail). Firefox has several long-standing,
// real bugs in exactly this space: an element that's been through a
// transform-driven animation getting cropped/clipped
// (bugzilla.mozilla.org/show_bug.cgi?id=944291), and `outline` specifically
// having repaint bugs when its style is set via JavaScript rather than a
// static CSS class (bugzilla.mozilla.org/show_bug.cgi?id=1364338) - exactly
// what framer-motion does. Rather than chase the precise mechanism, this
// splits the previously-single element in two: an outer motion.div that
// owns ONLY the transform-driven entrance animation (opacity/x) and never
// has an outline, and an inner plain div that owns the static outline/
// background/sizing and never has a transform applied to it. Neither
// element does both at once, which sidesteps this whole bug class by
// construction regardless of which exact Firefox quirk was at play.
export const TaskCreationField = (props: TaskCreationFieldProps) => {
  const { active, wide, id, children } = props;
  const [brand] = useToken('colors', ['brand']);
  const [surfaceBg] = useToken('colors', ['interaction.surface']);
  const [radiusSm] = useToken('radii', ['sm']);
  const [lineHeightModerate] = useToken('lineHeights', ['moderate']);

  return (
    <motion.div
      id={id}
      initial={{ opacity: 0, x: -6 }}
      animate={{ opacity: 1, x: 0 }}
      transition={{ duration: 0.15 }}
      style={{
        flex: wide ? '0 1 auto' : 'initial',
        minWidth: wide ? '8em' : 'auto',
        maxWidth: wide ? '24em' : 'none',
      }}
    >
      <div
        style={{
          width: '100%',
          boxSizing: 'border-box',
          // Only the title (wide) renders its own bare textarea with no
          // padding of its own - give it real breathing room so the active
          // treatment reads as a considered input, not a hairline drawn
          // tight around the text. The other steps wrap an already-padded
          // Chakra control (select/date-picker/etc) - adding more here
          // would just double it up.
          padding: wide ? '3px 8px' : '0',
          lineHeight: wide ? lineHeightModerate : 'normal',
          cursor: wide ? 'text' : 'default',
          outline: active ? `1.5px dashed ${brand}` : 'none',
          outlineOffset: active ? '3px' : '0',
          borderRadius: active ? radiusSm : '0',
          backgroundColor: active ? surfaceBg : 'transparent',
        }}
      >
        {children}
      </div>
    </motion.div>
  );
};
