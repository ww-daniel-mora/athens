import * as React from 'react';
import { Box, RadioCard } from '@chakra-ui/react';
import { GraphColor } from './GraphTile';

export interface GraphColorsProps {
  /** The colors to choose from. */
  colors: GraphColor[];
  color: GraphColor;
  onChange: (color: GraphColor) => void;
}

export const GraphColors = ({ colors, color, onChange }: GraphColorsProps) => (
  <RadioCard.Root value={color} onValueChange={details => onChange(details.value as GraphColor)}>
    <RadioCard.Label>Color</RadioCard.Label>
    <Box display="flex" flexWrap="wrap" gap={3}>
      {colors.map(choice => (
        <RadioCard.Item
          key={choice}
          value={choice}
          position="relative"
          flex="none"
          width="44px"
          height="44px"
          border="none"
          borderRadius="md"
          cursor="pointer"
          backgroundColor={`graph.${choice}`}
          _checked={{ outline: '2px solid', outlineColor: 'foreground.primary', outlineOffset: '2px', boxShadow: 'none' }}
          _focusWithin={{ boxShadow: 'focus' }}
        >
          <RadioCard.ItemHiddenInput aria-label={choice} />
        </RadioCard.Item>
      ))}
    </Box>
  </RadioCard.Root>
);
