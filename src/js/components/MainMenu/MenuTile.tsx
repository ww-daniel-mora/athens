import * as React from 'react';
import { Box, Button, ButtonProps, Text } from '@chakra-ui/react';

export interface MenuTileProps extends Omit<ButtonProps, 'name'> {
  /** What stands before the name, such as an icon or the tile of a graph. */
  lead: React.ReactNode;
  name: string;
  /** A quiet second line. */
  note?: string;
  /** Whether it is where the person is, or what is on. */
  isOn?: boolean;
  /** Puts the name under what stands before it, always or only where the menu is narrow. */
  isUpright?: boolean | 'narrow';
}

const flat = {
  '@container main-menu (min-width: 22rem)': { flexDirection: 'row', gap: '0.375rem', fontSize: 'sm' },
};

/** A button of the menu that is as large as a finger, and shares its row with others. */
export const MenuTile = ({ lead, name, note, isOn = false, isUpright = false, ...rest }: MenuTileProps) => (
  <Button
    variant="ghost"
    height="auto"
    minHeight="44px"
    minWidth={0}
    paddingInline={isUpright ? 1 : 3}
    paddingBlock={1}
    gap={isUpright ? 1 : 2.5}
    flexDirection={isUpright ? 'column' : 'row'}
    justifyContent={isUpright ? 'center' : 'flex-start'}
    textAlign={isUpright ? 'center' : 'start'}
    fontSize={isUpright ? 'xs' : 'var(--athens-menu-size)'}
    color="foreground.primary"
    border="var(--athens-button-edge)"
    boxShadow="var(--athens-button-shadow)"
    backgroundImage="var(--athens-button-image)"
    backgroundColor={isOn ? 'interaction.surface.active' : 'interaction.surface'}
    css={isUpright === 'narrow' ? flat : undefined}
    {...rest}
  >
    <Box as="span" display="inline-flex" flexShrink={0} fontSize="1.25em">{lead}</Box>
    <Box as="span" minWidth={0} maxWidth="100%" lineHeight="short">
      <Text as="span" display="block" fontWeight="medium" truncate>{name}</Text>
      {note && <Text as="span" display="block" fontSize="xs" fontWeight="normal" color="foreground.secondary" truncate>{note}</Text>}
    </Box>
  </Button>
);
