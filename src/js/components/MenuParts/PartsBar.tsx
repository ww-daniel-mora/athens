import * as React from 'react';
import { Flex } from '@chakra-ui/react';

export interface PartsBarProps {
  /** At the left end of a bar as wide as the screen. */
  start?: React.ReactNode;
  /** At its right end. */
  end?: React.ReactNode;
  children: React.ReactNode;
}

/** The bar that a theme can put at the bottom of a wide screen, with parts of the menus. */
export const PartsBar = ({ start, end, children }: PartsBarProps) => (
  <Flex
    // The theme makes room for it, and what floats finds it, by these.
    className="bottom-bar parts-bar chakra-theme menu-letters menu-surface"
    as="nav"
    aria-label="Main"
    position="fixed"
    zIndex={1}
    left="50%"
    transform="translateX(-50%)"
    bottom="calc(var(--parts-bar-gap) + var(--safe-area-inset-bottom))"
    width="var(--athens-bar-width)"
    maxWidth="calc(100% - 2 * var(--parts-bar-gap))"
    height="var(--parts-bar-height)"
    paddingInline={{ base: 3, lg: 5 }}
    alignItems="center"
    justifyContent="center"
    gap={{ base: 1, lg: 2 }}
    borderRadius="var(--athens-bar-corner)"
    boxShadow="var(--athens-panel-shadow), inset 0 1px var(--athens-divider)"
    userSelect="none"
  >
    <Flex flex="1 0 0" justifyContent="flex-start" gap={2} css={{ '&:empty': { display: 'none' } }}>{start}</Flex>
    {children}
    <Flex flex="1 0 0" justifyContent="flex-end" gap={2} css={{ '&:empty': { display: 'none' } }}>{end}</Flex>
  </Flex>
);
