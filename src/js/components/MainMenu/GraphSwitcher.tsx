import * as React from 'react';
import { Box, Button, Flex, IconButton, Menu, Portal, Text } from '@chakra-ui/react';
import { CheckmarkIcon, ChevronDownIcon, LinkIcon, PlusIcon } from '@/Icons/Icons';
import { GraphColor, GraphTile } from '@/Graphs/GraphTile';
import { MenuRow } from '@/MenuRow/MenuRow';
import { SimpleAvatar } from '@/utils/SimpleAvatar';
import { SimpleTooltip } from '@/utils/SimpleTooltip';

export interface Graph {
  uid: string;
  name: string;
  color: GraphColor;
  /** Words for who is in it. */
  people: string;
  address: string;
  /** Whether it is the one that is open. */
  'here?'?: boolean;
}

/** Someone who has this graph open in some window. */
export interface PersonHere {
  personId: string;
  username: string;
  color?: string;
  /** The page that the window shows. */
  pageTitle?: string;
}

export interface GraphSwitcherProps {
  /** Every graph of this person. One is `here?`. */
  graphs: Graph[];
  /** The other windows that have the graph open. */
  others?: PersonHere[];
  /** The name of the person who reads this. */
  me?: string;
  /** Whether the connection with the server is lost. */
  isOffline?: boolean;
  onOpenGraph(address: string): void;
  onNewGraph(): void;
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

/**
 * The graph that is open, who is in it and who is here. Pressing it shows all graphs, to go to another one or to make
 * one. Pressing a picture goes to where that person is.
 */
export const GraphSwitcher = (props: GraphSwitcherProps) => {
  const { graphs, others = [], me, isOffline = false, onOpenGraph, onNewGraph, onPressPerson, onCopyLink } = props;
  const here = graphs.find(graph => graph['here?']);
  if (!here) return null;
  const { name, color, people } = here;
  const note = isOffline ? 'No connection' : [people, whoIsHere(me, others)].filter(Boolean).join(', ');
  return (
    <Flex align="center" gap={1} minWidth={0} flex={1} data-testid="graph-row">
      <Menu.Root aria-label="Graphs" lazyMount unmountOnExit positioning={{ placement: 'bottom-start', flip: false, gutter: 4 }}>
        <Menu.Trigger asChild>
          <Button
            className="graph-switcher"
            variant="ghost"
            aria-label={`Graph: ${name}, ${note}`}
            flex="0 1 auto"
            minWidth={0}
            height="auto"
            minHeight="44px"
            paddingInline={2}
            paddingBlock={1}
            gap={3}
            justifyContent="flex-start"
            textAlign="start"
            fontSize="inherit"
            color="inherit"
          >
            <GraphTile name={name} color={color} size={32} />
            <Box as="span" minWidth={0} lineHeight="short">
              <Text as="span" display="block" fontWeight="semibold" truncate>{name}</Text>
              <Text as="span" display="block" fontSize="xs" fontWeight="normal" color="foreground.secondary" truncate title={note}>{note}</Text>
            </Box>
            <ChevronDownIcon boxSize={4} color="foreground.secondary" />
          </Button>
        </Menu.Trigger>
        <Portal>
          <Menu.Positioner>
            <Menu.Content
              bg="background.upper"
              padding={1.5}
              paddingBottom={0}
              minWidth="17rem"
              maxWidth="min(22rem, 94vw)"
              maxHeight="min(28rem, var(--available-height))"
              overflowY="auto"
              overscrollBehavior="contain"
            >
              {graphs.map(graph => (
                <Menu.Item
                  key={graph.uid}
                  value={graph.uid}
                  data-graph={graph.uid}
                  data-closes={graph['here?'] ? undefined : ''}
                  aria-current={graph['here?'] || undefined}
                  bg={graph['here?'] ? 'interaction.surface.hover' : undefined}
                  onClick={() => graph['here?'] || onOpenGraph(graph.address)}
                >
                  <MenuRow
                    lead={<GraphTile name={graph.name} color={graph.color} />}
                    name={graph.name}
                    note={graph.people}
                    end={graph['here?'] && <CheckmarkIcon />}
                  />
                </Menu.Item>
              ))}
              <Box position="sticky" bottom={0} bg="background.upper" paddingBottom={1.5}>
                <Menu.Separator borderColor="separator.divider" marginTop={0} />
                <Menu.Item value="new graph" data-closes="" onClick={onNewGraph}>
                  <MenuRow lead={<PlusIcon />} name="New graph" />
                </Menu.Item>
              </Box>
            </Menu.Content>
          </Menu.Positioner>
        </Portal>
      </Menu.Root>
      <Flex flexShrink={0} align="center" marginInlineStart="auto">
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
