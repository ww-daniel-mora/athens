import * as React from 'react';
import { Flex, Text } from '@chakra-ui/react';
import { SimpleSwitch } from '@/utils/SimpleSwitch';

export type AgentAccess = 'none' | 'read' | 'write';

export interface GraphAgentsProps {
  access: AgentAccess;
  onChange: (access: AgentAccess) => void;
}

/** What your own AI agents may do in a graph. A change is made at once. */
export const GraphAgents = ({ access, onChange }: GraphAgentsProps) => (
  <Flex as="section" aria-label="AI agents" direction="column" gap={2}>
    <Text fontWeight="medium" fontSize="sm">AI agents</Text>
    <SimpleSwitch minHeight="44px" isChecked={access !== 'none'} onChange={on => onChange(on ? 'read' : 'none')}>
      Your agents may read
    </SimpleSwitch>
    <SimpleSwitch minHeight="44px" isChecked={access === 'write'} onChange={on => onChange(on ? 'write' : 'read')}>
      Your agents may write
    </SimpleSwitch>
    <Text color="foreground.secondary" fontSize="sm">
      This is about your own tokens and the agents that you connected. A token that may only read does not write here either.
    </Text>
  </Flex>
);
