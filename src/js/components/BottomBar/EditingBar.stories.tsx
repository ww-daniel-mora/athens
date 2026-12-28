import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { Box, HStack, Text } from '@chakra-ui/react';
import { IndentIcon, OutdentIcon } from '../Icons/Icons';
import { EditingBar, EditingBarProps } from './EditingBar';

const meta = preview.meta({ component: EditingBar });

const noop = () => { };

const actions = {
  onOutdent: noop,
  onIndent: noop,
  onUndo: noop,
  onRedo: noop,
  onPageLink: noop,
  onCommand: noop,
  onDictate: noop,
  onHideKeyboard: noop,
};

const all = { canOutdent: true, canIndent: true, canUndo: true, canRedo: true };

const bar = (props: Partial<EditingBarProps>) => (
  <EditingBar {...actions} {...props} />
);

export const Default = meta.story({ render: () => bar(all) });

export const Disabled = meta.story({ render: () => bar({}) });

export const WithDictation = meta.story({ render: () => bar({ ...all, dictation: 'none' }) });

export const WhileDictating = meta.story({ render: () => bar({ ...all, dictation: 'listening' }) });

export const TopLevelBlock = meta.story({ render: () => bar({ canUndo: true }) });

export const FreshSession = meta.story({ render: () => bar({ canOutdent: true, canIndent: true }) });

export const IndentAndOutdentIcons = meta.story({ render: () => (
  <Box bg="background.upper" color="foreground.primary" p={4}>
    {[4, 6, 16].map(size => (
      <HStack key={size} gap={6} mb={4}>
        <Text width="4rem">{size * 4}px</Text>
        <OutdentIcon boxSize={size} />
        <IndentIcon boxSize={size} />
      </HStack>
    ))}
  </Box>
) });
