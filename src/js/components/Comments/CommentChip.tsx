import * as React from 'react';
import { Box, HStack, Text } from '@chakra-ui/react';
import { SimpleAvatar } from '@/utils/SimpleAvatar';

export interface CommentChipProps {
  /** Total comments across every thread on this block. */
  count: number;
  /** Display names of the most recent participants, most recent first. */
  participants?: string[];
  /** True when at least one thread on this block is still unresolved. */
  hasUnresolved?: boolean;
  /**
   * Reduced form: avatar stack only, no count and no unresolved dot.
   *
   * Used when this block's thread card is already visible in the margin
   * rail - the card carries the count and resolved state, and drawing
   * both at either end of the leader line was pure duplication (see
   * designs/comments/README.md's chip rule).
   */
  reduced?: boolean;
  onOpen?: () => void;
}

const MAX_AVATARS = 3;

/**
 * The always-visible marker that a block carries discussion.
 *
 * Deliberately independent of the "show comments" preference: before
 * this existed, turning comments off made a block with an active
 * conversation completely indistinguishable from one without - no count,
 * no dot, no trace. Visibility of the *conversation* is a preference;
 * the existence of one is not.
 */
export const CommentChip = ({
  count,
  participants = [],
  hasUnresolved = false,
  reduced = false,
  onOpen,
}: CommentChipProps) => {
  const shown = participants.slice(0, MAX_AVATARS);
  const label = `${count} comment${count === 1 ? '' : 's'}${hasUnresolved ? ', unresolved' : ''}`;

  return (
    <HStack
      as="button"
      type="button"
      aria-label={label}
      onClick={(e) => {
        e.stopPropagation();
        onOpen?.();
      }}
      className="comment-chip"
      layerStyle="touchTarget"
      gap={1.5}
      flex="none"
      alignSelf="center"
      justifySelf="flex-end"
      px={1}
      py={0.5}
      borderRadius="sm"
      cursor="pointer"
      color="foreground.secondary"
      transitionProperty="common"
      transitionDuration="fast"
      transitionTimingFunction="ease-in-out"
      _hover={{ bg: 'interaction.surface.hover' }}
      _focusVisible={{ shadow: 'focus', outline: 'none' }}
    >
      {shown.length > 0 && (
        // Overlapping stack. Negative margin on every avatar after the
        // first, rather than Chakra's AvatarGroup: a group of one renders
        // its own spacing/ring chrome for no reason, and one participant
        // is the common case on a block with a single short thread.
        <HStack gap={0} flex="none">
          {shown.map((name, i) => (
            <SimpleAvatar
              key={name + i}
              name={name}
              size="2xs"
              ml={i === 0 ? 0 : '-6px'}
              borderWidth="1px"
              borderStyle="solid"
              borderColor="background.floor"
            />
          ))}
        </HStack>
      )}

      {!reduced && (
        <>
          <Text fontSize="xs" lineHeight="1" fontVariantNumeric="tabular-nums">
            {count}
          </Text>
          {hasUnresolved && (
            // The one place accent is spent on this surface. Never the
            // only carrier of the state - the accessible name above says
            // "unresolved" too, so this is not colour-alone signalling.
            <Box
              aria-hidden
              flex="none"
              width="6px"
              height="6px"
              borderRadius="full"
              bg="badge"
            />
          )}
        </>
      )}
    </HStack>
  );
};
