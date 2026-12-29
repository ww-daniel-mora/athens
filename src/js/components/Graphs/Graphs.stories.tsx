import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { expect, fn, screen, waitFor } from 'storybook/test';
import { Flex } from '@chakra-ui/react';
import { GraphAgents } from './GraphAgents';
import { GraphForm } from './GraphForm';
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
const onSave = fn();
const onClose = fn();

export const Tiles = meta.story({
  render: () => <Flex gap={2}>{COLORS.map(color => <GraphTile key={color} name={color} color={color} />)}</Flex>,
});

export const Switcher = meta.story({
  render: () => <GraphSwitcher graphs={GRAPHS} onLook={onLook} onOpen={onOpen} onNew={onNew} onSettings={onSettings} />,
  play: async ({ canvas, userEvent }) => {
    await userEvent.click(canvas.getByRole('button', { name: /^Graph: ?Athens/ }));
    const rows = await screen.findAllByRole('menuitem');
    await expect(rows).toHaveLength(5);
    await expect(onLook).toHaveBeenCalled();
    await expect(rows[0]).toHaveAttribute('aria-current', 'true');
    await userEvent.click(screen.getByRole('menuitem', { name: /Diary/ }));
    await expect(onOpen).toHaveBeenCalledWith('/g/b/');
  },
});

export const SwitcherOpen = meta.story({
  render: () => <GraphSwitcher graphs={GRAPHS} onLook={onLook} onOpen={onOpen} onNew={onNew} onSettings={onSettings} />,
  play: async ({ canvas, userEvent }) => {
    await userEvent.click(canvas.getByRole('button', { name: /^Graph: ?Athens/ }));
    await waitFor(() => expect(screen.getByRole('menuitem', { name: 'Settings of Athens' })).toBeVisible());
  },
});

export const NewGraph = meta.story({
  render: () => <GraphForm open isNew name="" color="blue" colors={COLORS} onSave={onSave} onClose={onClose} />,
  play: async ({ userEvent }) => {
    await expect(await screen.findByRole('button', { name: 'Make graph' })).toBeDisabled();
    await userEvent.type(screen.getByLabelText('Name'), ' Garden ');
    await userEvent.click(screen.getByRole('radio', { name: 'green' }));
    await userEvent.click(screen.getByRole('button', { name: 'Make graph' }));
    await expect(onSave).toHaveBeenCalledWith('Garden', 'green');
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

const Settings = ({ isOwner, error, invite }: { isOwner: boolean; error?: string; invite?: GraphInvite }) => (
  <GraphForm open isNew={false} readOnly={!isOwner} name="Garden" color="green" colors={COLORS} onSave={onSave} onClose={onClose}>
    <GraphPeople {...people} isOwner={isOwner} error={error} invite={invite} />
    <GraphAgents access="read" onChange={onAccess} />
  </GraphForm>
);

export const ForAnOwner = meta.story({
  render: () => <Settings isOwner />,
  play: async ({ userEvent }) => {
    await expect(await screen.findByLabelText('Name')).toHaveValue('Garden');
    await waitFor(() => expect(screen.getByRole('radio', { name: 'green' })).toBeChecked());
    await expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    await expect(screen.queryByRole('button', { name: 'Change Daniel' })).toBeNull();
    await userEvent.click(screen.getByRole('button', { name: 'Change Ann' }));
    await userEvent.click(await screen.findByRole('menuitem', { name: 'Make an owner' }));
    await expect(people.onRole).toHaveBeenCalledWith('u2', 'owner');
    await userEvent.click(screen.getByLabelText('Your agents may write'));
    await expect(onAccess).toHaveBeenCalledWith('write');
  },
});

export const AddingSomeone = meta.story({
  render: () => <Settings isOwner invite={{ state: 'offered', email: 'bo@example.com', 'by-email?': false }} />,
  play: async ({ userEvent }) => {
    await userEvent.click(await screen.findByRole('button', { name: 'Add a person' }));
    await userEvent.type(screen.getByLabelText('Email of the person to add'), 'bo@example.com{Enter}');
    await expect(people.onAdd).toHaveBeenCalledWith('bo@example.com');
    await expect(onSave).not.toHaveBeenCalledWith('Garden', 'green');
    await userEvent.click(screen.getByRole('button', { name: 'Make an invite link' }));
    await expect(people.onInvite).toHaveBeenCalled();
  },
});

export const Refused = meta.story({
  render: () => <Settings isOwner error="This person is in the graph already." />,
  play: async () => {
    await expect(await screen.findByRole('alert')).toHaveTextContent('already');
  },
});

export const ForAMember = meta.story({
  render: () => <Settings isOwner={false} />,
  play: async ({ userEvent }) => {
    await expect(await screen.findByLabelText('Name')).toHaveAttribute('readonly');
    await expect(screen.queryByRole('radio')).toBeNull();
    await expect(screen.queryByRole('button', { name: 'Save' })).toBeNull();
    await expect(screen.queryByRole('button', { name: 'Add a person' })).toBeNull();
    await userEvent.click(screen.getByRole('button', { name: 'Leave this graph' }));
    await userEvent.click(screen.getByRole('button', { name: 'Leave' }));
    await expect(people.onLeave).toHaveBeenCalled();
  },
});
