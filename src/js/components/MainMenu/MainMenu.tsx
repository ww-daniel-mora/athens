import * as React from 'react';
import { Box, Flex } from '@chakra-ui/react';
import { GraphRow, GraphRowProps } from './GraphRow';
import { MenuFoot, MenuFootProps } from './MenuFoot';

export interface MainMenuProps extends MenuFootProps, Omit<GraphRowProps, 'name' | 'color' | 'people'> {
  /** The lists that grow, such as the shortcuts. They scroll, and the rest stays. */
  lists?: React.ReactNode;
}

/**
 * All that is not writing, once: the open graph, its lists, its places, the other graphs, and what is about Athens.
 * What stays the same is lowest, by the thumb. It knows nothing of where it opens.
 */
export const MainMenu = ({ lists, others, me, isOffline, onPressPerson, onCopyLink, ...foot }: MainMenuProps) => {
  const here = foot.graphs.find(graph => graph['here?']);
  return (
    <Flex
      direction="column"
      gap={2}
      minHeight={0}
      flex="0 1 auto"
      // On a low screen also the foot has no room.
      overflowY="auto"
      overscrollBehavior="contain" 
      paddingInline={3}
      paddingBottom={3}
    >
      {here && (
        <Box paddingInlineStart={2} flexShrink={0}>
          <GraphRow
            name={here.name}
            color={here.color}
            people={here.people}
            others={others}
            me={me}
            isOffline={isOffline}
            onPressPerson={onPressPerson}
            onCopyLink={onCopyLink}
          />
        </Box>
      )}
      <Lists isWide={foot.isWide}>{lists}</Lists>
      <MenuFoot {...foot} />
    </Flex>
  );
};

const Lists = ({ isWide, children }: { isWide?: boolean; children?: React.ReactNode }) => (
  <Box
    className="menu-lists"
    display={isWide ? 'grid' : 'block'}
    gridAutoFlow="column"
    gridAutoColumns="minmax(0, 1fr)"
    gap={2}
    // At least a title and a row.
    minHeight="4.5rem"
    flexShrink={1}
    overflowY="auto"
    css={{ '--menu-gutter': '0px', '--athens-current-end': '0px', '&:empty': { display: 'none' } }}
  >
    {children}
  </Box>
);
