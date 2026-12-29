import * as React from 'react';
import { Box, Flex, Text } from '@chakra-ui/react';

export interface MenuRowProps {
  /** What stands before the words, such as a tile or an icon. */
  lead: React.ReactNode;
  name: React.ReactNode;
  /** A quiet second line. */
  note?: React.ReactNode;
  /** What stands at the end, such as a check mark. */
  end?: React.ReactNode;
}

/** What a row of a menu shows: a tile or an icon, a name, and a quiet second line. */
export const MenuRow = ({ lead, name, note, end }: MenuRowProps) => (
  <Flex align="center" gap={3} flex={1} minWidth={0} paddingY={note ? 1 : 0}>
    <Flex flexShrink={0} width={7} justify="center">{lead}</Flex>
    <Box flex={1} minWidth={0}>
      <Text as="span" display="block" fontWeight={note ? 'semibold' : 'medium'} truncate>{name}</Text>
      {note && <Text as="span" display="block" color="foreground.secondary" fontSize="xs" truncate>{note}</Text>}
    </Box>
    {end}
  </Flex>
);
