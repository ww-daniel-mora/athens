import * as React from 'react';
import { Box, Button, ButtonProps, Text } from '@chakra-ui/react';
import { MenuIcon, XmarkIcon } from '@/Icons/Icons';
import { GraphColor, GraphTile } from '@/Graphs/GraphTile';

export interface DoorProps extends Omit<ButtonProps, 'color'> {
  /** The graph that is open. Leave out while it is not known. */
  graph?: { name: string; color: GraphColor } | null;
  isOpen: boolean;
}

/** The button of the menu. It names the open graph, so that it also says where you are. */
export const Door = React.forwardRef<HTMLButtonElement, DoorProps>(({ graph, isOpen, className = '', ...rest }, ref) => {
  const name = graph?.name ?? 'Menu';
  const Glyph = isOpen ? XmarkIcon : MenuIcon;
  return (
    <Button
      ref={ref}
      type="button"
      className={`menu-door ${className}`}
      data-item="menu"
      aria-label={graph ? `Menu, ${name}` : name}
      aria-expanded={isOpen}
      variant="ghost"
      height="40px"
      minWidth={0}
      flexShrink={1}
      gap={2}
      paddingInlineStart={graph ? 1.5 : 3}
      paddingInlineEnd={2.5}
      borderRadius="md"
      border="var(--athens-button-edge)"
      color="foreground.primary"
      backgroundColor={isOpen ? 'interaction.surface.active' : 'interaction.surface'}
      {...rest}
    >
      {graph && <GraphTile name={graph.name} color={graph.color} size={26} />}
      <Text as="span" fontSize="sm" fontWeight="semibold" truncate>{name}</Text>
      <Box as="span" display="inline-flex" flexShrink={0}><Glyph boxSize={5} /></Box>
    </Button>
  );
});
