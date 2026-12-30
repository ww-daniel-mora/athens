import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { expect, fn, screen, waitFor } from 'storybook/test';
import { Flex } from '@chakra-ui/react';
import { GraphAgents } from './GraphAgents';
import { GraphDeletion } from './GraphDeletion';
import { GraphForm } from './GraphForm';
import { GraphGroups } from './GraphGroups';
import { GraphLook } from './GraphLook';
import { GraphInvite, GraphPeople, GraphPerson } from './GraphPeople';
import { Graph, GraphSwitcher } from './GraphSwitcher';
import { GraphColor, GraphTile } from './GraphTile';

const meta = preview.meta({ component: GraphSwitcher });

const COLORS: GraphColor[] = ['blue', 'purple', 'green', 'red', 'teal', 'brown'];
const GRAPHS: Graph[] = [
  { uid: 'a', name: 'Athens', color: 'blue', people: '5 people', address: '/', 'here?': true },
  { uid: 'b', name: 'Diary', color: 'purple', people: 'Only you', address: '/g/b/', 'here?': false },
  { uid: 'c', name: 'The very long name of a graph about gardens and houses', color: 'green', people: 'You and Ann', address: '/g/c/', 'here?': false },
];

const onLook = fn();
const onOpen = fn();
const onNew = fn();
const onSettings = fn();
const onCopyLink = fn();
const onMake = fn();
const onClose = fn();

export const Tiles = meta.story({
  render: () => <Flex gap={2}>{COLORS.map(color => <GraphTile key={color} name={color} color={color} />)}</Flex>,
});

export const Switcher = meta.story({
  render: () => <GraphSwitcher graphs={GRAPHS} onLook={onLook} onOpen={onOpen} onNew={onNew} onCopyLink={onCopyLink} onSettings={onSettings} />,
  play: async ({ canvas, userEvent }) => {
    await userEvent.click(canvas.getByRole('button', { name: /^Graph: ?Athens/ }));
    const rows = await screen.findAllByRole('menuitem');
    await expect(rows).toHaveLength(6);
    await expect(onLook).toHaveBeenCalled();
    await expect(rows[0]).toHaveAttribute('aria-current', 'true');
    await userEvent.click(screen.getByRole('menuitem', { name: /Diary/ }));
    await expect(onOpen).toHaveBeenCalledWith('/g/b/');
  },
});

export const SwitcherOpen = meta.story({
  render: () => <GraphSwitcher graphs={GRAPHS} onLook={onLook} onOpen={onOpen} onNew={onNew} onCopyLink={onCopyLink} onSettings={onSettings} />,
  play: async ({ canvas, userEvent }) => {
    await userEvent.click(canvas.getByRole('button', { name: /^Graph: ?Athens/ }));
    await waitFor(() => expect(screen.getByRole('menuitem', { name: 'Settings of Athens' })).toBeVisible());
  },
});

export const NewGraph = meta.story({
  render: () => <GraphForm open colors={COLORS} onMake={onMake} onClose={onClose} />,
  play: async ({ userEvent }) => {
    await expect(await screen.findByRole('button', { name: 'Make graph' })).toBeDisabled();
    await userEvent.type(screen.getByLabelText('Name'), ' Garden ');
    await userEvent.click(screen.getByRole('radio', { name: 'green' }));
    await userEvent.click(screen.getByRole('button', { name: 'Make graph' }));
    await expect(onMake).toHaveBeenCalledWith('Garden', 'green');
  },
});

const PEOPLE: GraphPerson[] = [
  { uid: 'u1', name: 'Daniel', role: 'owner', 'me?': true },
  { uid: 'u2', name: 'Ann', role: 'member', 'me?': false },
];

const people = {
  people: PEOPLE, onAdd: fn(), onInvite: fn(), onCopy: fn(), onRole: fn(), onRemove: fn(), onLeave: fn(), onForget: fn(),
};
const onAccess = fn();
const onName = fn();
const onColor = fn();

const People = ({ isOwner, error, invite }: { isOwner: boolean; error?: string; invite?: GraphInvite }) => (
  <GraphPeople {...people} isOwner={isOwner} error={error} invite={invite} />
);

export const LookForAnOwner = meta.story({
  render: () => <GraphLook name="Garden" color="green" colors={COLORS} isOwner onName={onName} onColor={onColor} />,
  play: async ({ canvas, userEvent }) => {
    const name = canvas.getByLabelText('Name');
    await expect(canvas.getByRole('radio', { name: 'green' })).toBeChecked();
    await userEvent.click(canvas.getByRole('radio', { name: 'red' }));
    await expect(onColor).toHaveBeenCalledWith('red');

    onName.mockClear();
    await userEvent.type(name, ' notes ');
    await expect(onName).not.toHaveBeenCalled();
    // Enter, and then leaving the field, is one save.
    await userEvent.type(name, '{Enter}');
    await userEvent.tab();
    await expect(onName.mock.calls).toEqual([['Garden notes']]);
    await userEvent.clear(name);
    await userEvent.tab();
    await expect(name).toHaveValue('Garden');
    await expect(onName).toHaveBeenCalledTimes(1);
  },
});

export const LookForAMember = meta.story({
  render: () => <GraphLook name="Garden" color="green" colors={COLORS} isOwner={false} onName={onName} onColor={onColor} />,
  play: async ({ canvas }) => {
    await expect(canvas.getByText('Garden')).toBeVisible();
    await expect(canvas.queryByRole('textbox')).toBeNull();
    await expect(canvas.queryByRole('radio')).toBeNull();
  },
});

export const Agents = meta.story({
  render: () => (
    <GraphAgents
      graphs={GRAPHS.map((graph, i) => ({ ...graph, agents: (['write', 'none', 'read'] as const)[i] }))}
      onChange={onAccess}
    />
  ),
  play: async ({ canvas, userEvent }) => {
    const diary = canvas.getByLabelText('What your agents may do in Diary');
    await expect(diary).toHaveValue('none');
    await userEvent.selectOptions(diary, 'Read and write');
    await expect(onAccess).toHaveBeenCalledWith('b', 'write');
  },
});

export const ForAnOwner = meta.story({
  render: () => <People isOwner />,
  play: async ({ canvas, userEvent }) => {
    await expect(canvas.queryByRole('button', { name: 'Change Daniel' })).toBeNull();
    await userEvent.click(canvas.getByRole('button', { name: 'Change Ann' }));
    await userEvent.click(await screen.findByRole('menuitem', { name: 'Make an owner' }));
    await expect(people.onRole).toHaveBeenCalledWith('u2', 'owner');
  },
});

export const AddingSomeone = meta.story({
  render: () => <People isOwner invite={{ state: 'offered', email: 'bo@example.com', 'by-email?': false }} />,
  play: async ({ canvas, userEvent }) => {
    await userEvent.click(canvas.getByRole('button', { name: 'Add a person' }));
    await userEvent.type(canvas.getByLabelText('Email'), 'bo@example.com{Enter}');
    await expect(people.onAdd).toHaveBeenCalledWith('bo@example.com');
    await userEvent.click(canvas.getByRole('button', { name: 'Make an invite link' }));
    await expect(people.onInvite).toHaveBeenCalled();
  },
});

export const AddingSomeoneWhoSignsInFirst = meta.story({
  render: () => <People isOwner invite={{ state: 'sign-in-first', email: 'bo@example.com' }} />,
  play: async ({ canvas, userEvent }) => {
    await userEvent.click(canvas.getByRole('button', { name: 'Add a person' }));
    await expect(canvas.getByText(/first sign in with single sign-on/)).toBeVisible();
    await expect(canvas.queryByRole('button', { name: /invite/ })).toBeNull();
  },
});

export const Refused = meta.story({
  render: () => <People isOwner error="This person is in the graph already." />,
  play: async ({ canvas }) => {
    await expect(canvas.getByRole('alert')).toHaveTextContent('already');
  },
});

export const ForAMember = meta.story({
  render: () => <People isOwner={false} />,
  play: async ({ canvas, userEvent }) => {
    await expect(canvas.queryByRole('button', { name: 'Add a person' })).toBeNull();
    await userEvent.click(canvas.getByRole('button', { name: 'Leave this graph' }));
    await userEvent.click(canvas.getByRole('button', { name: 'Leave' }));
    await expect(people.onLeave).toHaveBeenCalled();
  },
});

export const ForSomeoneFromAGroup = meta.story({
  render: () => (
    <GraphPeople {...people} isOwner={false} people={PEOPLE.map(person => ({ ...person, groups: person['me?'] ? ['dnd'] : [] }))} />
  ),
  play: async ({ canvas }) => {
    // The group would let them in again.
    await expect(canvas.queryByRole('button', { name: 'Leave this graph' })).toBeNull();
  },
});

const onDelete = fn();

export const Deletion = meta.story({
  render: () => <GraphDeletion name="Garden notes" others={2} isDeleting={false} onDelete={onDelete} />,
  play: async ({ canvas, userEvent }) => {
    onDelete.mockClear();
    await userEvent.click(canvas.getByRole('button', { name: 'Delete this graph' }));
    await expect(canvas.getByText(/You and the 2 others/)).toBeVisible();
    const name = canvas.getByLabelText('Type Garden notes to delete it');
    const button = canvas.getByRole('button', { name: 'Delete for good' });
    await expect(button).toBeDisabled();
    await userEvent.type(name, 'garden notes{Enter}');
    await expect(button).toBeDisabled();
    await expect(onDelete).not.toHaveBeenCalled();
    await userEvent.click(canvas.getByRole('button', { name: 'Keep it' }));
    await userEvent.click(canvas.getByRole('button', { name: 'Delete this graph' }));
    await expect(canvas.getByLabelText('Type Garden notes to delete it')).toHaveValue('');
    await userEvent.type(canvas.getByLabelText('Type Garden notes to delete it'), 'Garden notes');
    await userEvent.click(canvas.getByRole('button', { name: 'Delete for good' }));
    await expect(onDelete).toHaveBeenCalledTimes(1);
  },
});

export const SomeoneFromAGroup = meta.story({
  render: () => (
    <GraphPeople
      {...people} isOwner
      people={[...PEOPLE, { uid: 'u3', name: 'Bo', role: 'member', 'me?': false, groups: ['dnd'] }]}
    />
  ),
  play: async ({ canvas, userEvent }) => {
    await expect(canvas.getByText('From dnd')).toBeVisible();
    await userEvent.click(canvas.getByRole('button', { name: 'Change Bo' }));
    await waitFor(() => expect(screen.getByRole('menuitem', { name: 'Make an owner' })).toBeVisible());
    await expect(screen.queryByRole('menuitem', { name: 'Remove from this graph' })).toBeNull();
  },
});

const groups = { onAdd: fn(), onRemove: fn(), onForget: fn() };

export const Groups = meta.story({
  render: () => <GraphGroups {...groups} groups={[{ uid: 'g1', name: 'dnd', people: 4 }]} mine={['dnd', 'readers']} isAdmin={false} />,
  play: async ({ canvas, userEvent }) => {
    await expect(canvas.getByText('4 people')).toBeVisible();
    await userEvent.click(canvas.getByRole('button', { name: 'Remove the group dnd' }));
    await userEvent.click(canvas.getByRole('button', { name: 'Keep' }));
    await expect(groups.onRemove).not.toHaveBeenCalled();
    await userEvent.click(canvas.getByRole('button', { name: 'Remove the group dnd' }));
    await userEvent.click(canvas.getByRole('button', { name: 'Remove' }));
    await expect(groups.onRemove).toHaveBeenCalledWith('g1');
    await userEvent.click(canvas.getByRole('button', { name: 'Add a group' }));
    await expect(canvas.queryByRole('button', { name: 'dnd' })).toBeNull();
    await expect(canvas.queryByRole('textbox')).toBeNull();
    await userEvent.click(canvas.getByRole('button', { name: 'readers' }));
    await expect(groups.onAdd).toHaveBeenCalledWith('readers');
  },
});

export const GroupsForAnAdmin = meta.story({
  render: () => <GraphGroups {...groups} groups={[]} mine={[]} isAdmin error="This is not a name of a group." />,
  play: async ({ canvas, userEvent }) => {
    await expect(canvas.getByRole('alert')).toBeVisible();
    await userEvent.click(canvas.getByRole('button', { name: 'Add a group' }));
    await userEvent.type(canvas.getByLabelText('Group'), ' family {Enter}');
    await expect(groups.onAdd).toHaveBeenCalledWith('family');
  },
});

export const GroupsOfADirectory = meta.story({
  render: () => (
    <GraphGroups
      {...groups} groups={[{ uid: 'g1', name: 'Design', people: 4 }]} mine={['Design']} isAdmin
      all={['Board', 'Design', 'Engineering', 'Finance', 'Front desk', 'Legal', 'Marketing', 'People and places in the north of the country']}
    />
  ),
  play: async ({ canvas, userEvent }) => {
    groups.onAdd.mockClear();
    await userEvent.click(canvas.getByRole('button', { name: 'Add a group' }));
    await expect(canvas.queryByRole('button', { name: 'Design' })).toBeNull();
    const search = canvas.getByRole('searchbox', { name: 'Search groups' });
    await expect(search).toHaveFocus();
    await userEvent.type(search, 'f{Enter}');
    await expect(groups.onAdd).not.toHaveBeenCalled();
    await userEvent.type(search, 'RONT{Enter}');
    await expect(groups.onAdd).toHaveBeenCalledWith('Front desk');
    await userEvent.type(search, 'x');
    await expect(canvas.getByRole('status')).toHaveTextContent('No matches');
    await userEvent.clear(search);
    await userEvent.click(canvas.getByRole('button', { name: 'Legal' }));
    await expect(groups.onAdd).toHaveBeenCalledWith('Legal');
    await userEvent.click(canvas.getByRole('button', { name: 'Cancel' }));
    await expect(canvas.queryByRole('searchbox')).toBeNull();
  },
});

export const DirectoryWithoutGroups = meta.story({
  render: () => <GraphGroups {...groups} groups={[]} mine={[]} isAdmin all={[]} />,
  play: async ({ canvas, userEvent }) => {
    await userEvent.click(canvas.getByRole('button', { name: 'Add a group' }));
    await expect(canvas.getByRole('status')).toHaveTextContent('No groups to add');
  },
});

export const NoGroupToAdd = meta.story({
  render: () => <GraphGroups {...groups} groups={[]} mine={[]} isAdmin={false} />,
  play: async ({ canvas, userEvent }) => {
    await userEvent.click(canvas.getByRole('button', { name: 'Add a group' }));
    await expect(canvas.getByText(/No groups to add/)).toBeVisible();
  },
});
