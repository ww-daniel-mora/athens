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
  /** The names of all groups, for an admin where a directory says them. Null until they are known. */
  all?: string[] | null;
  /** An admin can also name a group that they are not in, or choose it from `all`. */
  isAdmin: boolean;
  /** Why the last change was refused. */
  error?: string | null;
  onAdd: (name: string) => void;
  onRemove: (uid: string) => void;
  /** Called when the choice of a group opens or closes. */
  onForget: () => void;
}

const peopleIn = (count: number) => (count === 1 ? '1 person' : `${count} people`);

/** Finds a group by a part of its name. Enter adds the only one that is left. */
const AnyGroup = ({ groups, onAdd, onCancel }: { groups: string[] | null; onAdd: (name: string) => void; onCancel: () => void }) => {
  const [text, setText] = React.useState('');
  const wanted = text.trim().toLowerCase();
  const found = (groups ?? []).filter(group => group.toLowerCase().includes(wanted));

  return (
    <Flex direction="column" gap={2}>
      <Flex align="center" gap={3}>
        <Input
          type="search" aria-label="Search groups" placeholder="Search" value={text} flex={1} minWidth={0}
          autoFocus autoComplete="off" autoCapitalize="none" enterKeyHint="done"
          onChange={e => setText(e.target.value)}
          onKeyDown={e => {
            if (e.key === 'Enter' && found.length === 1) onAdd(found[0]);
          }}
        />
        <IconButton variant="ghost" size="sm" minWidth="44px" height="44px" aria-label="Cancel" onClick={onCancel}>
          <XmarkIcon />
        </IconButton>
      </Flex>
      {groups && !found.length && <Text role="status" color="foreground.secondary" fontSize="sm">{wanted ? 'No matches' : 'No groups to add'}</Text>}
      {/* Half a row shows that there are more below. */}
      <Box as="ul" aria-label="Groups to add" listStyleType="none" maxHeight="242px" overflowY="auto">
        {found.map(group => (
          <li key={group}>
            <Button variant="ghost" size="sm" minHeight="44px" width="100%" justifyContent="flex-start" onClick={() => onAdd(group)}>
              <Text as="span" truncate>{group}</Text>
            </Button>
          </li>
        ))}
      </Box>
    </Flex>
  );
};

/** Which groups of single sign-on can use a graph, for its owner. Each change is made at once. */
export const GraphGroups = ({ groups, mine, all, isAdmin, error, onAdd, onRemove, onForget }: GraphGroupsProps) => {
  const [adding, setAdding] = React.useState(false);
  const [removing, setRemoving] = React.useState<string | null>(null);
  const [name, setName] = React.useState('');
  const absent = (names: string[]) => names.filter(group => !groups.some(there => there.name === group));
  const offered = absent(mine ?? []);
  const cancel = <Button type="button" size="sm" minHeight="44px" variant="ghost" alignSelf="flex-start" onClick={() => show(false)}>Cancel</Button>;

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
                <ButtonGroup>
                  <Button size="sm" minHeight="44px" colorPalette="red" onClick={() => { setRemoving(null); onRemove(group.uid); }}>Remove</Button>
                  <Button size="sm" minHeight="44px" variant="ghost" onClick={() => setRemoving(null)}>Keep</Button>
                </ButtonGroup>
              </Box>
            )}
          </Box>
        ))}
      </Box>
      {adding && all !== undefined && <AnyGroup groups={all && absent(all)} onAdd={onAdd} onCancel={() => show(false)} />}
      {adding && all === undefined && (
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
            <Text fontSize="sm">No groups to add. New ones show after you sign in again.</Text>
          )}
          {isAdmin
            ? (
              <chakra.form onSubmit={add} display="flex" flexDirection="column" gap={2}>
                <Field.Root>
                  <Field.Label>Group</Field.Label>
                  <Input value={name} autoComplete="off" autoCapitalize="none" enterKeyHint="done" maxLength={200} onChange={e => setName(e.target.value)} />
                  <Field.HelperText color="foreground.secondary">
                    Spell it as your sign-in service does.
                  </Field.HelperText>
                </Field.Root>
                <ButtonGroup>
                  <Button type="submit" size="sm" minHeight="44px" disabled={!name.trim()}>Add</Button>
                  {cancel}
                </ButtonGroup>
              </chakra.form>
            )
            : cancel}
        </Flex>
      )}
      {!adding && (
        <Button variant="ghost" size="sm" minHeight="44px" alignSelf="flex-start" marginStart={-3} onClick={() => show(true)}>
          <PlusIcon /> Add a group
        </Button>
      )}
      {error && <Text role="alert" color="error" fontSize="sm">{error}</Text>}
    </Flex>
  );
};
