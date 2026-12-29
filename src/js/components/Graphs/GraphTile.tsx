import * as React from 'react';
import { Box } from '@chakra-ui/react';

export type GraphColor = 'blue' | 'purple' | 'green' | 'red' | 'teal' | 'brown';

interface GraphTileProps {
  name: string;
  color: GraphColor;
  /** The length of a side in pixels. */
  size?: number;
}

/** The color of a graph with the first letter of its name. The name has to stand beside it. */
export const GraphTile = ({ name, color, size = 28 }: GraphTileProps) => (
  <Box
    as="span"
    aria-hidden
    display="inline-grid"
    placeItems="center"
    flexShrink={0}
    width={`${size}px`}
    height={`${size}px`}
    borderRadius="md"
    backgroundColor={`graph.${color}`}
    color="graphContrast"
    fontWeight="bold"
    fontSize={`${Math.round(size / 2)}px`}
    lineHeight={1}
  >
    {/* By character, as a name can start with an emoji. */}
    {([...name.trim()][0] ?? '').toUpperCase()}
  </Box>
);
