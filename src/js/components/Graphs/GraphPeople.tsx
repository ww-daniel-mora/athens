import * as React from 'react';
import { Box, Button, ButtonGroup, Field, Flex, IconButton, Input, Menu, Text, chakra } from '@chakra-ui/react';
import { EllipsisHorizontalIcon, PlusIcon } from '@/Icons/Icons';
import { SimpleAvatar } from '@/utils/SimpleAvatar';

export type GraphRole = 'owner' | 'member';

export interface GraphPerson {
  uid: string;
  name: string;
  role: GraphRole;
  'me?': boolean;
  /** The groups of single sign-on that let the person in. */
  groups?: string[];
}

/** What to do for someone without an account, or how far their invite is. */
export type GraphInvite =
  | { state: 'sign-in-first'; email: string }
  | { state: 'offered'; email: string; 'by-email?': boolean }
  | { state: 'link'; url: string }
  | { state: 'sent'; email: string };

export interface GraphPeopleProps {
  people: GraphPerson[];
  /** Whether you may change who is in it. */
  isOwner: boolean;
  /** Why the last change was refused. */
  error?: string | null;
  invite?: GraphInvite | null;
  onAdd: (email: string) => void;
  onInvite: () => void;
  onCopy: (url: string) => void;
  onRole: (uid: string, role: GraphRole) => void;
  onRemove: (uid: string) => void;
  onLeave: () => void;
  /** Called when the field for an address opens or closes. */
  onForget: () => void;
}

const PersonMenu = ({ person, onRole, onRemove }: { person: GraphPerson } & Pick<GraphPeopleProps, 'onRole' | 'onRemove'>) => (
  <Menu.Root lazyMount unmountOnExit positioning={{ placement: 'bottom-end', strategy: 'fixed' }}>
    <Menu.Trigger asChild>
      <IconButton variant="ghost" size="sm" minWidth="44px" height="44px" aria-label={`Change ${person.name}`}>
        <EllipsisHorizontalIcon />
      </IconButton>
    </Menu.Trigger>
    {/* Not in a portal: the dialog hides what is outside of it. */}
    <Menu.Positioner>
      <Menu.Content bg="background.upper">
        {person.role === 'owner'
          ? <Menu.Item value="member" minHeight="44px" onClick={() => onRole(person.uid, 'member')}>Make a member</Menu.Item>
          : <Menu.Item value="owner" minHeight="44px" onClick={() => onRole(person.uid, 'owner')}>Make an owner</Menu.Item>}
        {/* A group would let them in again. */}
        {!person.groups?.length && (
          <Menu.Item value="remove" minHeight="44px" onClick={() => onRemove(person.uid)}>Remove from this graph</Menu.Item>
        )}
      </Menu.Content>
    </Menu.Positioner>
  </Menu.Root>
);

const InviteNote = ({ invite, onInvite, onCopy }: { invite: GraphInvite } & Pick<GraphPeopleProps, 'onInvite' | 'onCopy'>) => {
  switch (invite.state) {
    case 'sign-in-first':
      return (
        <Text fontSize="sm">
          {invite.email} has no account here yet. They get one when they first sign in with single sign-on. Then you can add them.
        </Text>
      );
    case 'offered':
      return (
        <>
          <Text fontSize="sm">{invite.email} has no account here yet. Whoever accepts an invite gets an account, and is in this graph only.</Text>
          <Button size="sm" alignSelf="flex-start" minHeight="44px" onClick={onInvite}>
            {invite['by-email?'] ? 'Email an invite' : 'Make an invite link'}
          </Button>
        </>
      );
    case 'link':
      return (
        <>
          <Text fontSize="sm">Send them this link. It works once, and is not shown again.</Text>
          <Text fontFamily="mono" fontSize="sm" userSelect="all" wordBreak="break-all">{invite.url}</Text>
          <Button size="sm" alignSelf="flex-start" minHeight="44px" onClick={() => onCopy(invite.url)}>Copy link</Button>
        </>
      );
    case 'sent':
      return <Text fontSize="sm">An invite is on its way to {invite.email}.</Text>;
  }
};

/** Who is in a graph. Each change is made at once. */
export const GraphPeople = ({ people, isOwner, error, invite, onAdd, onInvite, onCopy, onRole, onRemove, onLeave, onForget }: GraphPeopleProps) => {
  const [adding, setAdding] = React.useState(false);
  const [leaving, setLeaving] = React.useState(false);
  const [email, setEmail] = React.useState('');

  const showField = (show: boolean) => {
    setAdding(show);
    setEmail('');
    onForget();
  };

  // Someone is added when the list says so.
  const count = React.useRef(people.length);
  React.useEffect(() => {
    if (people.length > count.current) setAdding(false);
    count.current = people.length;
  }, [people.length]);

  const add = (e: React.FormEvent) => {
    e.preventDefault();
    if (email.trim()) onAdd(email.trim());
  };

  return (
    <Flex as="section" aria-label="People" direction="column" gap={2}>
      <Box as="ul" listStyleType="none">
        {people.map(person => (
          <Flex as="li" key={person.uid} align="center" gap={3} minHeight="48px" borderBottom="1px solid" borderColor="separator.divider">
            <SimpleAvatar size="xs" name={person.name} />
            <Text flex={1} minWidth={0} truncate>{person.name}{person['me?'] && ' (you)'}</Text>
            {person.role !== 'owner' && !!person.groups?.length && (
              <Text color="foreground.secondary" fontSize="sm" maxWidth="50%" truncate>From {person.groups.join(', ')}</Text>
            )}
            {person.role === 'owner' && <Text color="foreground.secondary" fontSize="sm">Owner</Text>}
            {isOwner && !person['me?'] && <PersonMenu person={person} onRole={onRole} onRemove={onRemove} />}
          </Flex>
        ))}
      </Box>
      {isOwner && (adding
        ? (
          <chakra.form onSubmit={add} display="flex" flexDirection="column" gap={2}>
            <Field.Root>
              <Field.Label>Email of the person to add</Field.Label>
              <Input
                autoFocus
                type="email"
                value={email}
                autoComplete="off"
                enterKeyHint="done"
                onChange={e => setEmail(e.target.value)}
              />
              <Field.HelperText color="foreground.secondary">
                They can read and change all of this graph, and see its history. They do not see your other graphs.
              </Field.HelperText>
            </Field.Root>
            <ButtonGroup>
              <Button type="submit" size="sm" minHeight="44px" disabled={!email.trim()}>Add</Button>
              <Button type="button" size="sm" minHeight="44px" variant="ghost" onClick={() => showField(false)}>Cancel</Button>
            </ButtonGroup>
          </chakra.form>
        )
        : (
          <Button variant="ghost" size="sm" minHeight="44px" alignSelf="flex-start" marginStart={-3} onClick={() => showField(true)}>
            <PlusIcon /> Add a person
          </Button>
        ))}
      {error && <Text role="alert" color="error" fontSize="sm">{error}</Text>}
      {adding && invite && <InviteNote invite={invite} onInvite={onInvite} onCopy={onCopy} />}
      {!isOwner && <Text color="foreground.secondary" fontSize="sm">Everyone here can read and change all of it. Only an owner can add people.</Text>}
      {people.length > 1 && (leaving
        ? (
          <Box>
            <Text fontSize="sm" mb={2}>You can then no longer open it. An owner can add you again.</Text>
            <ButtonGroup>
              <Button size="sm" minHeight="44px" colorPalette="red" onClick={onLeave}>Leave</Button>
              <Button size="sm" minHeight="44px" variant="ghost" onClick={() => setLeaving(false)}>Stay</Button>
            </ButtonGroup>
          </Box>
        )
        : (
          <Button variant="ghost" size="sm" minHeight="44px" alignSelf="flex-start" marginStart={-3} color="error" onClick={() => setLeaving(true)}>
            Leave this graph
          </Button>
        ))}
    </Flex>
  );
};
