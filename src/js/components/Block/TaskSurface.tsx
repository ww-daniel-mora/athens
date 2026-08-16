import * as React from 'react';
import { Box, Flex, Text } from '@chakra-ui/react';

export type TaskDensity = 'inline' | 'reference' | 'compact' | 'table' | 'board' | 'zoom';

export interface TaskSurfaceProps {
  density?: TaskDensity;
  creating?: boolean;
  status?: React.ReactNode;
  title: React.ReactNode;
  metadata?: React.ReactNode;
  action?: React.ReactNode;
  helper?: React.ReactNode;
  className?: string;
}

/**
 * Controlled task presentation shared by CLJS adapters. It owns only visual
 * grammar and density; graph reads, writes, routing, and editor behavior stay
 * with the caller. This keeps every task surface recognizably the same object
 * without hiding application state inside a second React model.
 */
export const TaskSurface = ({
  density = 'inline', creating = false, status, title, metadata, action, helper, className,
}: TaskSurfaceProps) => {
  const compact = density === 'compact' || density === 'reference' || density === 'table';
  const card = density === 'board';

  return (
    <Box
      className={className}
      data-task-surface={density}
      data-task-state={creating ? 'creating' : 'saved'}
      width="100%"
      minWidth={0}
      borderRadius="md"
      px={card ? 3 : 1}
      py={card ? 2.5 : 0.5}
      bg={creating ? 'interaction.surface' : 'transparent'}
      borderWidth="1px"
      borderColor={creating ? 'separator.border' : 'transparent'}
      transitionProperty="background-color, border-color, box-shadow"
      transitionDuration="fast"
      _hover={{ bg: creating ? 'interaction.surface' : 'interaction.surface.hover' }}
      _focusWithin={{ boxShadow: 'focusInset', borderColor: 'brand' }}
    >
      <Flex align="flex-start" gap={2} minWidth={0}>
        {status && <Box flex="0 0 auto" pt="0.2em">{status}</Box>}
        <Box flex="1 1 auto" minWidth={0}>
          <Box lineHeight="base" minWidth={0}>{title}</Box>
          {!compact && metadata && (
            <Flex
              data-task-metadata
              align="center"
              gap={1.5}
              mt={1}
              minWidth={0}
              flexWrap="wrap"
              color="foreground.secondary"
              fontSize="xs"
            >
              {metadata}
            </Flex>
          )}
        </Box>
        {action && <Box flex="0 0 auto">{action}</Box>}
      </Flex>
      {helper && (
        <Text mt={1} ml={6} fontSize="xs" color="foreground.secondary">
          {helper}
        </Text>
      )}
    </Box>
  );
};
