import * as React from 'react';
import { useToken } from '@chakra-ui/react';
import { motion, useReducedMotion } from 'framer-motion';

export interface FieldSlotProps {
  // Whether this is the currently-active step in a mad-libs tab-through
  // sequence - draws the dashed "you are here" outline agreed on in the
  // task-madlibs mockup (the pattern this component was originally built
  // for, before being generalized to any mad-libs consumer).
  active?: boolean;
  // Only a title-shaped field needs a deliberate width band (wide enough
  // to type real content, capped so it doesn't run the whole row) - every
  // other step sizes itself off its own control (select/input/date
  // picker/combobox).
  wide?: boolean;
  id?: string;
  // Called when focus enters or leaves the slot's control.
  onFocus?: () => void;
  onBlur?: () => void;
  children?: React.ReactNode;
}

// Originally athens.types.tasks.view/animated-field's TSX half (this file
// was named TaskCreationField.tsx), generalized and moved here once a
// second mad-libs consumer (Board's config sentence) confirmed it needed
// the exact same field-slot treatment with zero Task-specific behavior -
// it never had any to begin with (active/wide/children only). Relocation
// only; the implementation below (including its own hard-won history) is
// unchanged.
//
// Rewritten a second time from a first TSX attempt that still used Chakra
// style props/`css={{}}` on a Box - confirmed live neither worked: the
// element's generated class only ever picked up `flex`/`cursor`, never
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
// what framer-motion does. Split the previously-single element in two: an
// outer motion.div owning only the transform-driven entrance animation,
// and an inner plain div owning the static outline/background/sizing.
//
// Rewritten a FOURTH time (2026-08-15) after the *top* edge specifically
// turned out to be clipped, in every browser, unrelated to the Firefox bug
// above. Root cause: `outline` paints outside the element's own box
// (further out again with outline-offset), and this field sits inside a
// generic, shared, not-ours block-content wrapper that clips overflow
// (`overflow: hidden`) right at this field's own top edge, with no margin
// to spare there - confirmed live by walking the ancestor chain and
// finding that wrapper's own top coincides exactly with the field's top.
// `border` doesn't have this problem - it's drawn as part of the box
// itself (with box-sizing: border-box, it doesn't even change the box's
// size), so it can never escape past an ancestor that already contains the
// box. Switched outline -> border; kept a matching-width transparent
// border when inactive so toggling active doesn't shift layout.
export const FieldSlot = (props: FieldSlotProps) => {
  const { active, wide, id, onFocus, onBlur, children } = props;
  const reduceMotion = useReducedMotion();
  const [brand] = useToken('colors', ['brand']);
  const [surfaceBg] = useToken('colors', ['interaction.surface']);
  const [radiusSm] = useToken('radii', ['sm']);
  const [lineHeightModerate] = useToken('lineHeights', ['moderate']);

  return (
    <motion.div
      id={id}
      onFocus={onFocus}
      onBlur={onBlur}
      initial={reduceMotion ? false : { opacity: 0, x: -6 }}
      animate={{ opacity: 1, x: 0 }}
      transition={{ duration: reduceMotion ? 0 : 0.15 }}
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
          // Only a wide (title-shaped) field renders its own bare textarea
          // with no padding of its own - give it real breathing room so
          // the active treatment reads as a considered input, not a
          // hairline drawn tight around the text. Other steps wrap an
          // already-padded Chakra control (select/date-picker/combobox/
          // etc) - adding more here would just double it up.
          padding: wide ? '3px 8px' : '0',
          lineHeight: wide ? lineHeightModerate : 'normal',
          cursor: wide ? 'text' : 'default',
          // Same width either way so toggling `active` never shifts layout.
          border: active ? `1.5px dashed ${brand}` : '1.5px solid transparent',
          borderRadius: active ? radiusSm : '0',
          backgroundColor: active ? surfaceBg : 'transparent',
        }}
      >
        {children}
      </div>
    </motion.div>
  );
};
