import * as React from 'react';
import { Badge, Box, Button, ButtonProps } from '@chakra-ui/react';

export interface PartButtonProps extends Omit<ButtonProps, 'name'> {
  /** `line` for the lines at the top, `bar` for the bar at the bottom. */
  shape: 'line' | 'bar';
  word: string;
  /** The accessible name. It has `word` in it. */
  name?: string;
  icon: React.ElementType;
  /** Whether it is where the person is. */
  isHere?: boolean;
  /** How many are new; nothing for none. */
  badge?: string | null;
}

/** The look of a button that may be where the person is. */
export const herePart = (isHere: boolean): ButtonProps => (isHere ? {
  color: 'var(--athens-current-text)',
  bg: 'var(--athens-current)',
  boxShadow: 'var(--athens-current-shadow)',
  borderRadius: 'sm',
  _hover: { bg: 'var(--athens-current)' },
} : { color: 'foreground.primary' });

/**
 * A part of the menus as a button. In a line it is a word, and an icon where the line has
 * no room for words. In the bar it is an icon over a word.
 */
export const PartButton = React.forwardRef<HTMLButtonElement, PartButtonProps>(
  ({ shape, word, name = word, icon: Glyph, isHere = false, badge, ...rest }, ref) => {
    const isBar = shape === 'bar';
    return (
      <Button
        ref={ref}
        className="part-button"
        aria-label={name}
        title={isBar ? undefined : name}
        aria-current={isHere ? 'page' : undefined}
        data-active={isHere || undefined}
        variant="ghost"
        colorPalette="subtle"
        size="sm"
        position="relative"
        flexShrink={0}
        fontSize="var(--athens-menu-size)"
        border="var(--athens-button-edge)"
        boxShadow="var(--athens-button-shadow)"
        backgroundImage="var(--athens-button-image)"
        {...herePart(isHere)}
        {...(isBar
          ? { flexDirection: 'column', gap: 1, height: '3.5rem', minWidth: { base: 0, lg: '5.5rem' }, px: { base: 1.5, lg: 2 }, fontSize: 'xs' }
          : { px: 2 })}
        {...rest}
      >
        {isBar && <Glyph boxSize={5} />}
        {!isBar && (
          <Box as="span" css={{ '@container menu-line (min-width: 64rem)': { display: 'none' } }}><Glyph /></Box>
        )}
        <Box
          as="span"
          lineHeight="1"
          css={isBar ? undefined : { display: 'none', '@container menu-line (min-width: 64rem)': { display: 'inline' } }}
        >
          {word}
        </Box>
        {badge && (
          <Badge
            bg="badge"
            color="badgeContrast"
            size="xs"
            {...(isBar && { position: 'absolute', top: '2px', left: 'calc(50% + 8px)' })}
          >
            {/* The space keeps it apart from the word for those who hear it. */}
            {` ${badge}`}
          </Badge>
        )}
      </Button>
    );
  },
);
