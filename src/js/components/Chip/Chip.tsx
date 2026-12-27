import * as React from 'react';
import { Badge, Button, HStack } from '@chakra-ui/react';

// Small labels in a row that wraps. Every chip has the same height and the same
// space before its text, with a box around it or not, so labels line up beside
// and under each other.

// Also for a control above a row of chips that is to start where their text does.
export const chipInset = { paddingInline: 1.5, borderWidth: 0 } as const;

const LOOKS = {
  // A value.
  filled: { variant: 'subtle' },
  // A place for a value that is not there yet.
  empty: { variant: 'outline', borderStyle: 'dashed', color: 'foreground.secondary' },
  // Text only.
  plain: { variant: 'plain', color: 'foreground.secondary' },
} as const;

interface ChipProps {
  look?: keyof typeof LOOKS;
  title?: string;
  onClick?: React.MouseEventHandler;
  children: React.ReactNode;
}

export const Chip = ({ look = 'filled', title, onClick, children }: ChipProps) =>
  <Badge
    size="sm"
    display="flex"
    {...chipInset}
    whiteSpace="nowrap"
    cursor={onClick ? 'pointer' : undefined}
    title={title}
    onClick={onClick}
    {...LOOKS[look]}
  >
    {children}
  </Badge>;

// A button among chips.
export const ChipButton = ({ onClick, children }: Pick<ChipProps, 'onClick' | 'children'>) =>
  <Button size="xs" variant="ghost" {...chipInset} justifyContent="flex-start" onClick={onClick}>
    {children}
  </Button>;

interface ChipRowProps {
  className?: string;
  // Which side the chips keep to.
  side?: 'start' | 'end';
  onKeyDown?: React.KeyboardEventHandler;
  children: React.ReactNode;
}

export const ChipRow = ({ side = 'start', ...props }: ChipRowProps) =>
  <HStack gap={2} flexWrap="wrap" align="center" justify={`flex-${side}`} {...props} />;
