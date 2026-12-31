import * as React from 'react';
import { Box } from '@chakra-ui/react';

/** How a row of a menu that turns something on or off shows which it is. The row itself says it to those who hear it. */
export const SwitchMark = ({ isOn }: { isOn: boolean }) => (
  <Box
    as="span"
    aria-hidden
    flexShrink={0}
    marginStart="auto"
    width="2rem"
    height="1.25rem"
    padding="2px"
    borderRadius="full"
    backgroundColor={isOn ? 'accent' : 'foreground.tertiary'}
  >
    <Box
      as="span"
      display="block"
      boxSize="1rem"
      borderRadius="full"
      backgroundColor="background.upper"
      transform={isOn ? 'translateX(0.75rem)' : undefined}
      transition="transform 0.15s"
    />
  </Box>
);
