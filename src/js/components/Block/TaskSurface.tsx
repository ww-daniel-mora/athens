import * as React from 'react';
import { Box, Flex } from '@chakra-ui/react';

export type TaskDensity = 'inline' | 'reference' | 'compact' | 'table' | 'board' | 'zoom';

export interface TaskSurfaceProps {
  density?: TaskDensity;
  creating?: boolean;
  editing?: boolean;
  status?: React.ReactNode;
  title: React.ReactNode;
  metadata?: React.ReactNode;
  className?: string;
}

/**
 * Controlled task presentation shared by CLJS adapters. It owns only visual
 * grammar and density; graph reads, writes, routing, and editor behavior stay
 * with the caller. This keeps every task surface recognizably the same object
 * without hiding application state inside a second React model.
 */
export const TaskSurface = ({
  density = 'inline', creating = false, editing = false, status, title, metadata, className,
}: TaskSurfaceProps) => {
  const compact = density === 'compact' || density === 'reference' || density === 'table';
  const card = density === 'board';

  return (
    <Box
      className={className}
      data-task-surface={density}
      data-task-state={creating ? 'creating' : editing ? 'editing' : 'saved'}
      width="100%"
      minWidth={0}
      borderRadius="md"
      px={card ? 3 : 1}
      py={card ? 2.5 : 0.5}
      bg={creating || editing ? 'interaction.surface' : 'transparent'}
      borderWidth="1px"
      borderColor={creating || editing ? 'separator.border' : 'transparent'}
      transitionProperty="background-color, border-color, box-shadow"
      transitionDuration="fast"
      _hover={{ bg: creating || editing ? 'interaction.surface' : 'interaction.surface.hover' }}
      _focusWithin={{ boxShadow: 'focusInset', borderColor: 'brand' }}
    >
      <Flex align="flex-start" gap={2} minWidth={0}>
        {status && (
          <Flex
            data-task-status-slot
            flex="0 0 auto"
            align="center"
            // The creation title's reviewed input treatment has one 4px
            // block inset before its first line. Keep the corresponding
            // optical alignment in this shared presentation component;
            // individual CLJS adapters must not offset Taskbox themselves.
            pt={creating ? 1 : 0}
          >
            {status}
          </Flex>
        )}
        <Box flex="1 1 auto" minWidth={0}>
          <Box data-task-title-slot lineHeight="base" minWidth={0}>{title}</Box>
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
      </Flex>
    </Box>
  );
};
