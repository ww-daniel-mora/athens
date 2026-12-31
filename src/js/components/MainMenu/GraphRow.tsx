import * as React from 'react';
import { Box, Flex, IconButton, Text } from '@chakra-ui/react';
import { LinkIcon } from '@/Icons/Icons';
import { GraphColor, GraphTile } from '@/Graphs/GraphTile';
import { SimpleAvatar } from '@/utils/SimpleAvatar';
import { SimpleTooltip } from '@/utils/SimpleTooltip';

/** Someone who has this graph open in some window. */
export interface PersonHere {
  personId: string;
  username: string;
  color?: string;
  /** The page that the window shows. */
  pageTitle?: string;
}

export interface GraphRowProps {
  name: string;
  color: GraphColor;
  /** Who is in the graph, in a few words. */
  people: string;
  /** The other windows that have the graph open. */
  others?: PersonHere[];
  /** The name of the person who reads this. */
  me?: string;
  /** Whether the connection with the server is lost. */
  isOffline?: boolean;
  onPressPerson(personId: string): void;
  onCopyLink(): void;
}

/** Who else is here, in a few words, or nothing. `me` is the person who reads them. */
export const whoIsHere = (me: string | undefined, others: PersonHere[] = []) => {
  const names = [...new Set(others.map(other => other.username))].filter(name => name !== me);
  if (names.length === 0) return others.length === 0 ? '' : `open in ${others.length + 1} windows`;
  if (names.length === 1) return `${names[0]} is here`;
  return names.length === 2 ? `${names[0]} and ${names[1]} are here` : `${names.length} others are here`;
};

/** The graph that is open, who is in it and who is here. Pressing a picture goes to where that person is. */
export const GraphRow = ({ name, color, people, others = [], me, isOffline = false, onPressPerson, onCopyLink }: GraphRowProps) => {
  const note = isOffline ? 'No connection' : [people, whoIsHere(me, others)].filter(Boolean).join(', ');
  return (
    <Flex align="center" gap={3} minWidth={0} flex={1} data-testid="graph-row">
      <GraphTile name={name} color={color} size={32} />
      <Box flex={1} minWidth={0} lineHeight="short">
        <Text fontWeight="semibold" truncate>{name}</Text>
        <Text fontSize="xs" color="foreground.secondary" truncate title={note}>{note}</Text>
      </Box>
      <Flex flexShrink={0} align="center">
        {others.filter(other => other.pageTitle && other.username !== me).slice(0, 3).map(person => (
          <SimpleTooltip key={person.personId} label={`${person.username} is on ${person.pageTitle}`}>
            <IconButton
              aria-label={`${person.username} is on ${person.pageTitle}`}
              variant="ghost"
              size="sm"
              borderRadius="full"
              data-closes
              onClick={() => onPressPerson(person.personId)}
            >
              <SimpleAvatar name={person.username} bg={person.color} size="2xs" />
            </IconButton>
          </SimpleTooltip>
        ))}
        <SimpleTooltip label={`Copy link to ${name}`}>
          <IconButton aria-label={`Copy link to ${name}`} variant="ghost" colorPalette="subtle" size="sm" onClick={onCopyLink} data-closes>
            <LinkIcon />
          </IconButton>
        </SimpleTooltip>
      </Flex>
    </Flex>
  );
};
