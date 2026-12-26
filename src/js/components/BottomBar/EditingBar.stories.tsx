import * as React from 'react';
import { Box, ChakraProvider, HStack, Text } from '@chakra-ui/react';
import { theme } from '../../theme/theme';
import { IndentIcon, OutdentIcon } from '../Icons/Icons';
import { EditingBar, EditingBarProps } from './EditingBar';

const noop = () => { };

const actions = {
  onOutdent: noop,
  onIndent: noop,
  onUndo: noop,
  onRedo: noop,
  onPageLink: noop,
  onCommand: noop,
  onHideKeyboard: noop,
};

const all = { canOutdent: true, canIndent: true, canUndo: true, canRedo: true };

const bar = (props: Partial<EditingBarProps>) => (
  <ChakraProvider value={theme}>
    <EditingBar {...actions} {...props} />
  </ChakraProvider>
);

export const Default = () => bar(all);

export const Disabled = () => bar({});

export const TopLevelBlock = () => bar({ canUndo: true });

export const FreshSession = () => bar({ canOutdent: true, canIndent: true });

export const IndentAndOutdentIcons = () => (
  <ChakraProvider value={theme}>
    <Box bg="background.upper" color="foreground.primary" p={4}>
      {[4, 6, 16].map(size => (
        <HStack key={size} gap={6} mb={4}>
          <Text width="4rem">{size * 4}px</Text>
          <OutdentIcon boxSize={size} />
          <IndentIcon boxSize={size} />
        </HStack>
      ))}
    </Box>
  </ChakraProvider>
);
