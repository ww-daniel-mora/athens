import * as React from 'react';
import { HStack, IconButton } from '@chakra-ui/react';
import { SimpleAvatar } from '@/utils/SimpleAvatar';
import { SimpleTooltip } from '@/utils/SimpleTooltip';
import type { PersonHere } from './GraphSwitcher';

/** The others who look at the same page. Pressing one goes to where they are. */
export const PeopleOnPage = ({ people, onPressPerson }: { people: PersonHere[]; onPressPerson(personId: string): void }) => (
  <HStack gap={1} data-testid="people-on-page">
    {people.slice(0, 5).map(({ personId, username, color }) => (
      <SimpleTooltip key={personId} label={`${username} is on this page`}>
        <IconButton
          aria-label={`${username} is on this page`}
          variant="ghost"
          size="sm"
          borderRadius="full"
          onClick={() => onPressPerson(personId)}
        >
          <SimpleAvatar name={username} bg={color} size="2xs" />
        </IconButton>
      </SimpleTooltip>
    ))}
  </HStack>
);
