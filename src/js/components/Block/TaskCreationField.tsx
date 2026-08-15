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
// `var(...)` either. Sidesteps all of it: a plain motion.div with a plain
// `style` object (guaranteed to render exactly as given, no Chakra
// involved) plus `useToken` to resolve the few real design tokens this
// needs to their raw values up front - the same escape hatch
// Container.tsx already uses for v3's removed useTheme() (see its own
// comment).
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
        lineHeight: wide ? lineHeightModerate : 'normal',
        cursor: wide ? 'text' : 'default',
        outline: active ? `1.5px dashed ${brand}` : 'none',
        outlineOffset: active ? '2px' : '0',
        borderRadius: active ? radiusSm : '0',
        backgroundColor: active ? surfaceBg : 'transparent',
      }}
    >
      {children}
    </motion.div>
  );
};
