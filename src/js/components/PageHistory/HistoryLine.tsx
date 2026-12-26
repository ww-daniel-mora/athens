import * as React from 'react';
import { Box, Text } from '@chakra-ui/react';
import { BulletIcon } from '@/Icons/Icons';

interface HistoryLineProps {
  uid: string;
  /** How far in it is; 0 for a block right under the page. */
  depth: number;
  /** The name of the property that it is, if it is one. */
  label?: string | null;
  /** Shows the plain text with somebody's cursor in it, instead of the children. */
  cursor?: { text: string; caret: number; name: string; color: string } | null;
  children?: React.ReactNode;
}

const Cursor = ({ name, color }: { name: string; color: string }) => (
  <Box
    as="span"
    className="history-cursor"
    position="relative"
    borderLeft="2px solid"
    borderColor={color}
    marginRight="-2px"
  >
    <Box
      as="span"
      position="absolute"
      left="-2px"
      bottom="100%"
      paddingX="6px"
      borderRadius="4px 4px 4px 0"
      bg={color}
      color="white"
      fontSize="xs"
      fontWeight="semibold"
      lineHeight="1.5"
      whiteSpace="nowrap"
      userSelect="none"
      zIndex={3}
    >
      {name}
    </Box>
  </Box>
);

/** A block of a page as it was. */
export const HistoryLine = ({ uid, depth, label, cursor, children }: HistoryLineProps) => {
  const ref = React.useRef<HTMLDivElement>(null);
  const active = !!cursor;

  React.useEffect(() => {
    if (active) ref.current?.scrollIntoView({ block: 'nearest' });
  }, [active]);

  return (
    <Box
      ref={ref}
      role="listitem"
      className="history-line"
      data-uid={uid}
      data-active={active || undefined}
      display="flex"
      gap={1}
      marginLeft={`${depth * 1.5}em`}
      paddingX={1}
      paddingY="2px"
      borderRadius="sm"
      bg={active ? 'interaction.surface.hover' : undefined}
      // Clear of the toolbar above and the player below.
      scrollMarginTop="calc(var(--app-header-height, 3rem) + 2rem)"
      scrollMarginBottom="12rem"
    >
      <Box as="span" aria-hidden flexShrink={0} height="1.5em" display="flex" alignItems="center" color="foreground.secondary">
        <BulletIcon boxSize="1em" />
      </Box>
      {label && <Text as="span" flexShrink={0} color="foreground.secondary">{label}</Text>}
      <Box flex="1" minWidth={0} maxWidth="80ch" minHeight="1.5em" wordBreak="break-word">
        {cursor ? (
          <Box as="span" whiteSpace="pre-wrap">
            {cursor.text.slice(0, cursor.caret)}
            <Cursor name={cursor.name} color={cursor.color} />
            {cursor.text.slice(cursor.caret)}
          </Box>
        ) : children}
      </Box>
    </Box>
  );
};

/** The blocks of a page as it was: to read, not to change. */
export const HistoryLines = ({ children }: { children: React.ReactNode }) => (
  // A disabled fieldset turns off every control in it, such as the checkbox of a
  // to-do, which would change the page of today.
  <Box
    as="fieldset"
    // @ts-ignore: Box does not type the props of the element it renders
    disabled
    border="0"
    margin={0}
    padding={0}
    minWidth={0}
    css={{ '& .block-embed': { pointerEvents: 'none' } }}
  >
    <Box role="list" aria-label="The page as it was">{children}</Box>
  </Box>
);
