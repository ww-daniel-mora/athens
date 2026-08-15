import * as React from 'react';
import { useToken } from '@chakra-ui/react';
import { motion } from 'framer-motion';

export interface AnimatedTaskRowProps {
  children?: React.ReactNode;
}

// Ported out of left_sidebar/tasks.cljs's sidebar-task-el, which rendered
// this as a Chakra `Flex` with `:as (.-div motion)` plus framer-motion's
// initial/animate/exit props mixed in with Chakra style props (display/
// align/gap) on the same element - the exact "as breaks chakra(motion.div)"
// combination documented broken in chakra-ui/chakra-ui#7062, and the same
// shape that silently dropped most of TaskCreationField's style props (see
// the chakra_css_bug_diagnosis memory - Chakra v3 dropped its own
// framer-motion dependency over this unfixed conflict). This one hadn't
// visibly broken yet only because it never passed a `transition` prop (the
// specific prop that's confirmed to trigger the corruption) - not because
// the underlying combination is safe. Same fix as TaskCreationField.tsx:
// plain motion.div, no Chakra component in the same element, real values
// resolved up front via useToken instead of Chakra style props.
export const AnimatedTaskRow = ({ children }: AnimatedTaskRowProps) => {
  const [gap1] = useToken('spacing', ['1']);

  return (
    <motion.div
      initial={{ opacity: 0, height: 0 }}
      animate={{ opacity: 1, height: 'auto' }}
      exit={{ opacity: 0, height: 0 }}
      style={{
        display: 'flex',
        alignItems: 'baseline',
        gap: gap1,
      }}
    >
      {children}
    </motion.div>
  );
};
