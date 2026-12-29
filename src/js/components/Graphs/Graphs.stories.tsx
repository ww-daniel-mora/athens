import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { expect, fn, screen, waitFor } from 'storybook/test';
import { Flex } from '@chakra-ui/react';
import { GraphForm } from './GraphForm';
import { Graph, GraphSwitcher } from './GraphSwitcher';
import { GraphColor, GraphTile } from './GraphTile';

const meta = preview.meta({ component: GraphSwitcher });

const COLORS: GraphColor[] = ['blue', 'purple', 'green', 'red', 'teal', 'brown'];
const GRAPHS: Graph[] = [
  { uid: 'a', name: 'Athens', color: 'blue', people: '5 people', address: '/', 'here?': true },
  { uid: 'b', name: 'Diary', color: 'purple', people: 'Only you', address: '/g/b/', 'here?': false },
  { uid: 'c', name: 'The very long name of a graph about gardens and houses', color: 'green', people: 'You and Ann', address: '/g/c/', 'here?': false },
];

const onOpen = fn();
const onNew = fn();
const onSettings = fn();
const onSave = fn();
const onClose = fn();

export const Tiles = meta.story({
  render: () => <Flex gap={2}>{COLORS.map(color => <GraphTile key={color} name={color} color={color} />)}</Flex>,
});

export const Switcher = meta.story({
  render: () => <GraphSwitcher graphs={GRAPHS} onOpen={onOpen} onNew={onNew} onSettings={onSettings} />,
  play: async ({ canvas, userEvent }) => {
    await userEvent.click(canvas.getByRole('button', { name: /^Graph: ?Athens/ }));
    const rows = await screen.findAllByRole('menuitem');
    await expect(rows).toHaveLength(5);
    await expect(rows[0]).toHaveAttribute('aria-current', 'true');
    await userEvent.click(screen.getByRole('menuitem', { name: /Diary/ }));
    await expect(onOpen).toHaveBeenCalledWith('/g/b/');
  },
});

export const SwitcherOpen = meta.story({
  render: () => <GraphSwitcher graphs={GRAPHS} onOpen={onOpen} onNew={onNew} onSettings={onSettings} />,
  play: async ({ canvas, userEvent }) => {
    await userEvent.click(canvas.getByRole('button', { name: /^Graph: ?Athens/ }));
    await waitFor(() => expect(screen.getByRole('menuitem', { name: 'Settings of Athens' })).toBeVisible());
  },
});

export const NewGraph = meta.story({
  render: () => <GraphForm open isNew name="" color="blue" colors={COLORS} people={[]} onSave={onSave} onClose={onClose} />,
  play: async ({ userEvent }) => {
    await expect(await screen.findByRole('button', { name: 'Make graph' })).toBeDisabled();
    await userEvent.type(screen.getByLabelText('Name'), ' Garden ');
    await userEvent.click(screen.getByRole('radio', { name: 'green' }));
    await userEvent.click(screen.getByRole('button', { name: 'Make graph' }));
    await expect(onSave).toHaveBeenCalledWith('Garden', 'green');
  },
});

export const ForAnOwner = meta.story({
  render: () => <GraphForm open isNew={false} name="Garden" color="green" colors={COLORS} people={['Daniel', 'Ann']} onSave={onSave} onClose={onClose} />,
  play: async () => {
    await expect(await screen.findByLabelText('Name')).toHaveValue('Garden');
    await waitFor(() => expect(screen.getByRole('radio', { name: 'green' })).toBeChecked());
  },
});

export const ForAMember = meta.story({
  render: () => <GraphForm open isNew={false} readOnly name="Garden" color="green" colors={COLORS} people={['Daniel', 'Ann']} onSave={onSave} onClose={onClose} />,
  play: async () => {
    await expect(await screen.findByLabelText('Name')).toHaveAttribute('readonly');
    await expect(screen.queryByRole('radio')).toBeNull();
    await expect(screen.queryByRole('button', { name: 'Save' })).toBeNull();
  },
});
