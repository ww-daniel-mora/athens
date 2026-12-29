import * as React from 'react';
import { expect, fn, userEvent, waitFor, within } from 'storybook/test';
import preview from '../../../../.storybook/preview';
import nameplate from '../../../cljs/athens/features/themes/impl/nameplate.css?raw';
import folio from '../../../cljs/athens/features/themes/impl/folio.css?raw';
import pebble from '../../../cljs/athens/features/themes/impl/pebble.css?raw';
import hiFi from '../../../cljs/athens/features/themes/impl/hi_fi.css?raw';
import consoleTheme from '../../../cljs/athens/features/themes/impl/console.css?raw';
import index from '../../../cljs/athens/features/themes/impl/index.css?raw';
import { readTheme, themeStyle } from '../theme/themeFile';
import { ThemePicker } from './ThemePicker';

const base = readTheme(nameplate);
const choice = (css: string, isOwn = false) => {
  const theme = readTheme(css);
  return { id: theme.name, name: theme.name, isOwn, style: themeStyle([base, theme], false) };
};
const own = ':root { --athens-name: "A theme with quite a long name of its own"; --athens-menu: #ffe08a; }';

const meta = preview.meta({
  title: 'Sections/ThemePicker',
  component: ThemePicker,
  args: {
    themes: [nameplate, folio, pebble, hiFi, consoleTheme, index].map(css => choice(css)),
    chosen: 'Nameplate',
    onChoose: fn(),
    onAdd: fn(() => null),
    onRemove: fn(),
    cssOf: () => nameplate,
  },
});

export const Default = meta.story({
  play: async ({ canvasElement, args }) => {
    const canvas = within(canvasElement);
    await expect(canvas.getByRole('radio', { name: 'Nameplate' })).toBeChecked();
    await userEvent.click(canvas.getByRole('radio', { name: 'Hi-Fi' }));
    await expect(args.onChoose).toHaveBeenCalledWith('Hi-Fi');
    await expect(canvas.queryByRole('button', { name: /^Remove/ })).toBeNull();
  },
});

export const OwnTheme = meta.story({
  args: {
    themes: [choice(nameplate), choice(own, true)],
    chosen: 'A theme with quite a long name of its own',
  },
  play: async ({ canvasElement, args }) => {
    await userEvent.click(within(canvasElement).getByRole('button', { name: /^Remove A theme/ }));
    await expect(args.onRemove).toHaveBeenCalledWith('A theme with quite a long name of its own');
  },
});

export const NotATheme = meta.story({
  args: { onAdd: fn(() => 'Athens does not know the property --athens-pge.') },
  play: async ({ canvasElement, args }) => {
    const canvas = within(canvasElement);
    const file = new File([own], 'mine.css', { type: 'text/css' });
    await userEvent.upload(canvas.getByLabelText('Theme file'), file);
    await waitFor(() => expect(canvas.getByRole('alert')).toHaveTextContent('--athens-pge'));
    await expect(args.onAdd).toHaveBeenCalledWith(own, 'mine.css');
  },
});

export const Phone = meta.story({
  decorators: [Story => <div style={{ width: '20rem' }}><Story /></div>],
});
