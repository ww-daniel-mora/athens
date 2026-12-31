import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { Button } from '@chakra-ui/react';
import { expect, fn, screen, userEvent, waitFor } from 'storybook/test';
import { ProviderForm } from './ProviderForm';

const choices = [
  { name: 'Anthropic', address: 'https://api.anthropic.com/v1', model: 'claude-haiku-5-5' },
  { name: 'OpenAI', address: 'https://api.openai.com/v1', model: 'gpt-6-luna' },
];

const meta = preview.meta({ component: ProviderForm, args: { open: true, choices, onAdd: fn(), onClose: fn() } });

const field = (name: string) => screen.findByLabelText(name);
const add = () => screen.getByRole('button', { name: 'Add' });

/** One that Athens knows needs only a key. */
export const Known = meta.story({
  play: async ({ args }) => {
    await expect(await field('Model')).toHaveValue('claude-haiku-5-5');
    await expect(screen.queryByLabelText('Address')).toBeNull();
    await expect(add()).toBeDisabled();
    await userEvent.type(await field('Key'), 'typed for Anthropic');
    await userEvent.selectOptions(await field('Provider'), 'OpenAI');
    // A key never goes along to another provider.
    await expect(await field('Key')).toHaveValue('');
    await expect(await field('Model')).toHaveValue('gpt-6-luna');
    await userEvent.type(await field('Key'), 'k');
    await userEvent.click(add());
    await expect(args.onAdd).toHaveBeenCalledWith({ name: 'OpenAI', address: 'https://api.openai.com/v1', model: 'gpt-6-luna', key: 'k' });
  },
});

/** Any other needs an address, and perhaps no key. It is called after its host. */
export const Other = meta.story({
  play: async ({ args }) => {
    await userEvent.selectOptions(await field('Provider'), 'Other');
    await expect(await field('Model')).toHaveValue('');
    await userEvent.type(await field('Address'), ' http://ollama:11434/v1 ');
    await expect(add()).toBeDisabled();
    await userEvent.type(await field('Model'), 'qwen3:8b');
    await userEvent.click(add());
    await expect(args.onAdd).toHaveBeenCalledWith({ name: 'ollama:11434', address: 'http://ollama:11434/v1', model: 'qwen3:8b' });
  },
});

/** What was typed is gone when it opens again. */
export const Again = meta.story({
  render: (args) => {
    const [open, setOpen] = React.useState(false);
    return <><Button onClick={() => setOpen(true)}>Open</Button><ProviderForm {...args} open={open} onClose={() => setOpen(false)} /></>;
  },
  play: async () => {
    await userEvent.click(screen.getByRole('button', { name: 'Open' }));
    await userEvent.type(await field('Key'), 'secret');
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    await userEvent.click(screen.getByRole('button', { name: 'Open' }));
    await expect(await field('Key')).toHaveValue('');
  },
});
