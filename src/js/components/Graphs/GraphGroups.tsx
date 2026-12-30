import * as React from 'react';
import { Box, Button, ButtonGroup, Field, Flex, IconButton, Input, Text, chakra } from '@chakra-ui/react';
import { PlusIcon, XmarkIcon } from '@/Icons/Icons';

export interface GraphGroup {
  uid: string;
  name: string;
  /** How many people here are in it. */
  people: number;
}

export interface GraphGroupsProps {
  groups: GraphGroup[];
  /** The names of the groups that you are in. Null until they are known. */
  mine: string[] | null;
  /** An admin can also name a group that they are not in. */
  isAdmin: boolean;
  /** Why the last change was refused. */
  error?: string | null;
  onAdd: (name: string) => void;
  onRemove: (uid: string) => void;
  /** Called when the choice of a group opens or closes. */
  onForget: () => void;
}

const peopleIn = (count: number) => (count === 1 ? '1 person' : `${count} people`);

/** Which groups of single sign-on can use a graph, for its owner. Each change is made at once. */
export const GraphGroups = ({ groups, mine, isAdmin, error, onAdd, onRemove, onForget }: GraphGroupsProps) => {
  const [adding, setAdding] = React.useState(false);
  const [removing, setRemoving] = React.useState<string | null>(null);
  const [name, setName] = React.useState('');
  const offered = (mine ?? []).filter(group => !groups.some(there => there.name === group));

  const show = (open: boolean) => {
    setAdding(open);
    setName('');
    onForget();
  };

  // A group is added when the list says so.
  const count = React.useRef(groups.length);
  React.useEffect(() => {
    if (groups.length > count.current) setAdding(false);
    count.current = groups.length;
  }, [groups.length]);

  const add = (e: React.FormEvent) => {
    e.preventDefault();
    if (name.trim()) onAdd(name.trim());
  };

  return (
    <Flex as="section" aria-label="Groups" direction="column" gap={2}>
      <Text color="foreground.secondary" fontSize="sm">
        Everyone in these groups can read and change all of this graph. Who is in a group is managed where you sign in, not here.
      </Text>
      <Box as="ul" listStyleType="none">
        {groups.map(group => (
          <Box as="li" key={group.uid} borderBottom="1px solid" borderColor="separator.divider">
            <Flex align="center" gap={3} minHeight="48px">
              <Text flex={1} minWidth={0} truncate>{group.name}</Text>
              <Text color="foreground.secondary" fontSize="sm" flexShrink={0}>{peopleIn(group.people)}</Text>
              <IconButton
                variant="ghost" size="sm" minWidth="44px" height="44px"
                aria-label={`Remove the group ${group.name}`}
                onClick={() => setRemoving(group.uid)}
              >
                <XmarkIcon />
              </IconButton>
            </Flex>
            {removing === group.uid && (
              <Box pb={3}>
                <Text fontSize="sm" mb={2}>Whoever is here only through this group can then no longer open the graph.</Text>
                <ButtonGroup>
                  <Button size="sm" minHeight="44px" colorPalette="red" onClick={() => { setRemoving(null); onRemove(group.uid); }}>Remove</Button>
                  <Button size="sm" minHeight="44px" variant="ghost" onClick={() => setRemoving(null)}>Keep</Button>
                </ButtonGroup>
              </Box>
            )}
          </Box>
        ))}
      </Box>
      {adding
        ? (
          <Flex direction="column" gap={3}>
            {offered.length > 0 && (
              <Box>
                <Text fontSize="sm" mb={2}>Your groups</Text>
                <Flex gap={2} wrap="wrap">
                  {offered.map(group => (
                    <Button key={group} size="sm" minHeight="44px" maxWidth="100%" variant="outline" onClick={() => onAdd(group)}>
                      <Text as="span" truncate>{group}</Text>
                    </Button>
                  ))}
                </Flex>
              </Box>
            )}
            {mine && !offered.length && !isAdmin && (
              <Text fontSize="sm">You can add a group that you are in yourself, and there is none to add. Athens learns your groups when you sign in.</Text>
            )}
            {isAdmin
              ? (
                <chakra.form onSubmit={add} display="flex" flexDirection="column" gap={2}>
                  <Field.Root>
                    <Field.Label>Name of the group</Field.Label>
                    <Input value={name} autoComplete="off" autoCapitalize="none" enterKeyHint="done" maxLength={200} onChange={e => setName(e.target.value)} />
                    <Field.HelperText color="foreground.secondary">
                      As an admin you can add any group. Write it exactly as your single sign-on service does.
                    </Field.HelperText>
                  </Field.Root>
                  <ButtonGroup>
                    <Button type="submit" size="sm" minHeight="44px" disabled={!name.trim()}>Add</Button>
                    <Button type="button" size="sm" minHeight="44px" variant="ghost" onClick={() => show(false)}>Cancel</Button>
                  </ButtonGroup>
                </chakra.form>
              )
              : <Button size="sm" minHeight="44px" variant="ghost" alignSelf="flex-start" onClick={() => show(false)}>Cancel</Button>}
          </Flex>
        )
        : (
          <Button variant="ghost" size="sm" minHeight="44px" alignSelf="flex-start" marginStart={-3} onClick={() => show(true)}>
            <PlusIcon /> Add a group
          </Button>
        )}
      {error && <Text role="alert" color="error" fontSize="sm">{error}</Text>}
    </Flex>
  );
};
