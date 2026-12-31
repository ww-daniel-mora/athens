import * as React from 'react';
import { Box } from '@chakra-ui/react';
import { PartButton, PartButtonProps } from './PartButton';
import { PartsPopover } from './PartsPopover';

export interface PartsMenuProps extends PartButtonProps {
  children: React.ReactNode;
}

/** A button that opens a part of the menus, such as the shortcuts. */
export const PartsMenu = ({ children, ...button }: PartsMenuProps) => (
  <PartsPopover label={button.word} shape={button.shape} trigger={() => <PartButton {...button} />}>
    <Box width="17rem" maxWidth="100%" paddingBlock={3} paddingInline={1}>{children}</Box>
  </PartsPopover>
);
