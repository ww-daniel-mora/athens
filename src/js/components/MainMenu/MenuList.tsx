import * as React from 'react';
import { Box, Button, Text } from '@chakra-ui/react';
import { ChevronDownIcon } from '@/Icons/Icons';

export interface MenuListProps {
  title: string;
  /** How many there are. Leave out while that is not known. */
  count?: number;
  /** Whether some are left out until the list is unfolded. */
  isLonger: boolean;
  isUnfolded: boolean;
  onToggle(): void;
  className?: string;
  children?: React.ReactNode;
}

/** A list of the menu under its title. A long one shows its first rows until it is unfolded. */
export const MenuList = ({ title, count, isLonger, isUnfolded, onToggle, className, children }: MenuListProps) => (
  <Box as="section" className={className} aria-label={title} minWidth={0}>
    <Button
      variant="ghost"
      width="100%"
      height="2rem"
      paddingInline={2}
      gap={2}
      fontSize="xs"
      fontWeight="semibold"
      color="foreground.secondary"
      textTransform="var(--athens-label-case)"
      letterSpacing="var(--athens-label-spacing)"
      layerStyle="touchTarget"
      disabled={!isLonger}
      _disabled={{ opacity: 1, cursor: 'default' }}
      aria-expanded={isLonger ? isUnfolded : undefined}
      onClick={onToggle}
    >
      <Text as="span" flex={1} textAlign="start" truncate>{title}</Text>
      {count !== undefined && <Text as="span" fontWeight="normal" className="menu-list-count">{count}</Text>}
      {isLonger && <ChevronDownIcon boxSize={4} transform={isUnfolded ? 'rotate(180deg)' : undefined} transition="transform 0.15s" />}
    </Button>
    {children}
  </Box>
);
