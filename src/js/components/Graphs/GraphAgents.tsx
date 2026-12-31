import * as React from 'react';
import { Box, Flex, NativeSelect, Text } from '@chakra-ui/react';
import { Graph } from '@/MainMenu/GraphSwitcher';
import { GraphTile } from './GraphTile';

export type AgentAccess = 'none' | 'read' | 'write';

export interface GraphAgentsProps {
  graphs: (Pick<Graph, 'uid' | 'name' | 'color'> & { agents: AgentAccess })[];
  onChange: (uid: string, access: AgentAccess) => void;
}

/** What your own AI agents may do in each graph. A change is made at once. */
export const GraphAgents = ({ graphs, onChange }: GraphAgentsProps) => (
  <Box as="ul" listStyleType="none">
    {graphs.map(({ uid, name, color, agents }) => (
      <Flex as="li" key={uid} align="center" gap={3} minHeight="48px" paddingBlock={1}>
        <GraphTile name={name} color={color} />
        <Text flex={1} minWidth={0} truncate>{name}</Text>
        <NativeSelect.Root width="10rem" flexShrink={0}>
          <NativeSelect.Field
            aria-label={`What your agents may do in ${name}`}
            value={agents}
            onChange={e => onChange(uid, e.target.value as AgentAccess)}
          >
            <option value="none">Nothing</option>
            <option value="read">Read</option>
            <option value="write">Read and write</option>
          </NativeSelect.Field>
          <NativeSelect.Indicator />
        </NativeSelect.Root>
      </Flex>
    ))}
  </Box>
);
