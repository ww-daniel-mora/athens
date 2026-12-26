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

// One field of a mad-libs sentence.
//
// Two elements: the outer one moves in, the inner one has the border. Firefox
// clips the outline of an element that a transform has moved. A border, not an
// outline, marks the active field: an outline is painted outside the box, where
// the block's content clips it. Colours and radii go through useToken, because an
// inline style cannot name Chakra's tokens.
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
