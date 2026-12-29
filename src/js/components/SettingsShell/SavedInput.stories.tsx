import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { expect, fn, screen, waitFor } from 'storybook/test';
import { SavedInput } from './SavedInput';

const meta = preview.meta({ component: SavedInput });

const onSave = fn();
// The answers of the server, given by hand.
let answer: (name: string) => void;

const Name = () => {
  const [name, setName] = React.useState('Ada');
  answer = setName;
  return <SavedInput aria-label="Name" value={name} onSave={onSave} />;
};

const start = () => {
  onSave.mockClear();
  return screen.getByRole<HTMLInputElement>('textbox', { name: 'Name' });
};
const saved = () => onSave.mock.calls.map(([text]) => text);

export const SavesOnce = meta.story({
  render: () => <Name />,
  play: async ({ userEvent }) => {
    const field = start();
    await userEvent.click(field);
    await userEvent.tab();
    await expect(saved()).toEqual([]);
    await userEvent.clear(field);
    await userEvent.type(field, ' Grace {Enter}');
    await userEvent.tab();
    await expect(saved()).toEqual(['Grace']);
    answer('Grace');
    await waitFor(() => expect(field).toHaveValue('Grace'));
    await userEvent.clear(field);
    await userEvent.tab();
    await expect(field).toHaveValue('Grace');
    await expect(saved()).toEqual(['Grace']);
  },
});

export const TypingWhileAnAnswerComes = meta.story({
  render: () => <Name />,
  play: async ({ userEvent }) => {
    const field = start();
    await userEvent.clear(field);
    await userEvent.type(field, 'Grace');
    await userEvent.tab();
    // Back to the first name, before and after the answer.
    await userEvent.clear(field);
    await userEvent.type(field, 'Ad');
    answer('Grace');
    await userEvent.type(field, 'a');
    await expect(field).toHaveValue('Ada');
    await userEvent.tab();
    await expect(saved()).toEqual(['Grace', 'Ada']);
  },
});

export const ASaveBeforeTheAnswer = meta.story({
  render: () => <Name />,
  play: async ({ userEvent }) => {
    const field = start();
    for (const name of ['Grace', 'Ada']) {
      await userEvent.clear(field);
      await userEvent.type(field, name);
      await userEvent.tab();
    }
    await expect(saved()).toEqual(['Grace', 'Ada']);
    answer('Grace');
    answer('Ada');
    await expect(field).toHaveValue('Ada');
  },
});

export const EnterTriesAgain = meta.story({
  render: () => <Name />,
  play: async ({ userEvent }) => {
    const field = start();
    await userEvent.clear(field);
    await userEvent.type(field, 'Grace{Enter}');
    await userEvent.type(field, '{Enter}');
    await expect(saved()).toEqual(['Grace', 'Grace']);
  },
});

export const LeavingTriesAgain = meta.story({
  render: () => <Name />,
  play: async ({ userEvent }) => {
    const field = start();
    await userEvent.clear(field);
    await userEvent.type(field, 'Grace');
    await userEvent.tab();
    await userEvent.click(field);
    await userEvent.tab();
    await expect(saved()).toEqual(['Grace', 'Grace']);
  },
});
