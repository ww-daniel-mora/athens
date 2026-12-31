import * as React from 'react';
import { Box } from '@chakra-ui/react';
import { PartsPopover } from '@/MenuParts/PartsPopover';
import { Door, DoorProps } from './Door';

export interface DoorMenuProps {
  shape: 'line' | 'bar';
  graph?: DoorProps['graph'];
  /** Whether the menu has two lists, which stand beside each other. */
  isWide?: boolean;
  children: React.ReactNode;
}

/** The button of the menu on a wide screen, with the menu at it. */
export const DoorMenu = ({ shape, graph, isWide = false, children }: DoorMenuProps) => (
  <PartsPopover
    label="Menu"
    shape={shape}
    trigger={isOpen => <Door graph={graph} isOpen={isOpen} maxWidth="15rem" {...(shape === 'bar' && { height: '3rem', marginInlineStart: 2 })} />}
  >
    <Box display="flex" flexDirection="column" minHeight={0} width={isWide ? '36rem' : '22rem'} maxWidth="100%" paddingTop={3}>{children}</Box>
  </PartsPopover>
);
