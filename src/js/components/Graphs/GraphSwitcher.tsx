import * as React from 'react';
import { Box, Button, Menu, Portal, Text, VisuallyHidden } from '@chakra-ui/react';
import { CheckmarkIcon, ChevronDownIcon, LinkIcon, PlusIcon, SettingsIcon } from '@/Icons/Icons';
import { MenuRow } from '@/MenuRow/MenuRow';
import { useBackCloses } from '@/hooks/useBackCloses';
import { sheetPopoverContent, sheetPopoverPositioner } from '@/utils/bottomSheet';
import { GraphColor, GraphTile } from './GraphTile';

export interface Graph {
  uid: string;
  name: string;
  color: GraphColor;
  /** Words for who is in it. */
  people: string;
  address: string;
  /** Whether it is the one that is open. */
  'here?': boolean;
}

export interface GraphSwitcherProps {
  graphs: Graph[];
  /** Called when the menu opens. */
  onLook: () => void;
  onOpen: (address: string) => void;
  onNew: () => void;
  onCopyLink: () => void;
  onSettings: () => void;
}

/**
 * The name of the open graph, and a menu with all of them. It knows nothing of where it stands. On a narrow screen the
 * menu is a sheet on the bottom edge.
 */
export const GraphSwitcher = ({ graphs, onLook, onOpen, onNew, onCopyLink, onSettings }: GraphSwitcherProps) => {
  const [open, setOpen] = React.useState(false);
  useBackCloses(open, () => setOpen(false));
  const here = graphs.find(graph => graph['here?'])!;

  return (
    <Menu.Root lazyMount unmountOnExit open={open} onOpenChange={details => { setOpen(details.open); if (details.open) onLook(); }} positioning={{ placement: 'bottom-start' }}>
      <Menu.Trigger asChild>
        <Button
          className="graph-switcher"
          variant="ghost"
          size="sm"
          paddingX={2}
          gap={2}
          flexShrink={1}
          minWidth={0}
          height="auto"
          minHeight="44px"
          paddingY={0.5}
          maxWidth={{ base: '44vw', md: '13rem' }}
        >
          <GraphTile name={here.name} color={here.color} size={26} />
          <VisuallyHidden>Graph:</VisuallyHidden>
          <Box as="span" minWidth={0} textAlign="start" lineHeight="short">
            <Text as="span" display="block" color="foreground.primary" fontWeight="semibold" truncate>{here.name}</Text>
            <Text as="span" display="block" color="foreground.secondary" fontSize="xs" fontWeight="normal" truncate>{here.people}</Text>
          </Box>
          <ChevronDownIcon color="foreground.secondary" boxSize={3.5} />
        </Button>
      </Menu.Trigger>
      <Portal>
        {open && (
          <Box position="fixed" inset={0} bg="blackAlpha.500" zIndex="dropdown" display={{ md: 'none' }} aria-hidden />
        )}
        <Menu.Positioner css={sheetPopoverPositioner}>
          <Menu.Content
            css={sheetPopoverContent}
            // Above the bar for editing, which stays while a block is edited.
            zIndex={{ mdDown: 'dropdown' }}
            aria-label="Graphs"
            padding={1.5}
            bg="background.upper"
            minWidth={{ md: '17rem' }}
            maxWidth={{ mdDown: '100%', md: '22rem' }}
            maxHeight={{ mdDown: '75dvh', md: 'min(32rem, 80dvh)' }}
            overflowY="auto"
            borderBottomRadius={{ mdDown: 0 }}
          >
            {graphs.map(graph => (
              <Menu.Item
                key={graph.uid}
                value={graph.uid}
                aria-current={graph['here?'] || undefined}
                bg={graph['here?'] ? 'interaction.surface.hover' : undefined}
                onClick={() => onOpen(graph.address)}
              >
                <MenuRow
                  lead={<GraphTile name={graph.name} color={graph.color} />}
                  name={graph.name}
                  note={graph.people}
                  end={graph['here?'] && <CheckmarkIcon />}
                />
              </Menu.Item>
            ))}
            <Menu.Separator borderColor="separator.divider" />
            <Menu.Item value="new graph" onClick={onNew}>
              <MenuRow lead={<PlusIcon />} name="New graph" />
            </Menu.Item>
            <Menu.Item value="copy link" onClick={onCopyLink}>
              <MenuRow lead={<LinkIcon />} name={`Copy link to ${here.name}`} />
            </Menu.Item>
            <Menu.Item value="settings of this graph" onClick={onSettings}>
              <MenuRow lead={<SettingsIcon />} name={`Settings of ${here.name}`} />
            </Menu.Item>
          </Menu.Content>
        </Menu.Positioner>
      </Portal>
    </Menu.Root>
  );
};
