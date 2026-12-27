import * as React from 'react';
import { Box, Flex, IconButton, IconButtonProps } from '@chakra-ui/react';

// A row is a line of text with controls beside it: a bullet, an arrow, a
// checkbox, a count. The theme defines its two measures: --row-line, the height
// of a line of text, and --row-height, the height of the row, which is larger
// under a finger. Everything here takes its height from them, so a control and
// a first line of plain text have the same middle. A first line with a height of
// its own, such as a heading, a quote or code, is up to 6px off. The row
// puts a control in its place, so a control must not set its own height or offset.

const inRow = {
  display: 'flex',
  alignItems: 'center',
  alignSelf: 'flex-start',
  flexShrink: 0,
  height: 'var(--row-height)',
} as const;

// For the text of a row, the text and its editor alike.
export const rowText = {
  paddingBlock: 'calc((var(--row-height) - var(--row-line)) / 2)',
} as const;

interface RowSlotProps {
  // Where the slot goes in a grid around it.
  gridArea?: string;
  children: React.ReactNode;
}

// Holds any control level with a first line of plain text.
export const RowSlot = ({ gridArea, children }: RowSlotProps) =>
  <Box css={{ ...inRow, gridArea }}>{children}</Box>;

interface RowProps {
  // The control before the text.
  lead?: React.ReactNode;
  children: React.ReactNode;
}

// A control, then text that can take many lines.
export const Row = ({ lead, children }: RowProps) =>
  <Flex gap={1}>
    {lead && <RowSlot>{lead}</RowSlot>}
    <Box flex="1 1 auto" minWidth={0}>{children}</Box>
  </Flex>;

// A button that is one glyph as large as the text, such as a bullet.
export const RowButton = ({ css, ...props }: IconButtonProps & React.RefAttributes<HTMLButtonElement>) =>
  <IconButton
    variant="ghost"
    colorPalette="subtle"
    size="sm"
    css={[
      {
        position: 'relative',
        justifyContent: 'center',
        zIndex: 2,
        width: 'auto',
        minWidth: 0,
        padding: 0,
        fontSize: 'inherit',
        '@media (pointer: coarse)': { minWidth: 'var(--touch-target)' },
        '& svg': { pointerEvents: 'none', overflow: 'visible', width: '1em', height: '1em' },
        '& svg *': { vectorEffect: 'non-scaling-stroke' },
      },
      ...[css].flat(),
      inRow,
      { minHeight: 0 },
    ]}
    {...props}
  />;
