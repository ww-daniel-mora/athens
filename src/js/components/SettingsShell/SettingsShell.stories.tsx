import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { expect, fn, screen, waitFor } from 'storybook/test';
import { Text } from '@chakra-ui/react';
import { BellIcon, PaletteIcon, PeopleIcon, PersonIcon } from '@/Icons/Icons';
import { GraphTile } from '@/Graphs/GraphTile';
import { SettingsGroup, SettingsShell, SettingsShellProps } from './SettingsShell';

const meta = preview.meta({ component: SettingsShell });

const GROUPS: SettingsGroup[] = [
  { id: 'you', title: 'You', affects: 'About you, in every graph.', sections: [
    { id: 'profile', title: 'Profile', icon: PersonIcon, settings: ['Your name', 'Log out'] },
  ] },
  { id: 'device', title: 'This device', affects: 'Only for this device.', sections: [
    { id: 'look', title: 'Look', icon: PaletteIcon, settings: ['Dark mode', 'Theme'] },
    { id: 'notifications', title: 'Notifications', icon: BellIcon, settings: ['Mentions', 'Comments'] },
  ] },
  { id: 'graph', title: 'The very long name of a graph about gardens and houses', affects: 'For everyone in the graph.',
    mark: <GraphTile name="The" color="green" size={20} />, sections: [
      { id: 'people', title: 'People', icon: PeopleIcon, settings: ['Add a person'], savesItself: true },
    ] },
];

const onClose = fn();

const Settings = ({ section: first = 'profile', isListed: listed = true, outcome }: { section?: string; isListed?: boolean } & Pick<SettingsShellProps, 'outcome'>) => {
  const [section, setSection] = React.useState(first);
  const [isListed, setListed] = React.useState(listed);
  return (
    <SettingsShell
      open
      groups={GROUPS}
      section={section}
      isListed={isListed}
      outcome={outcome}
      onSection={id => { setSection(id); setListed(false); }}
      onList={() => setListed(true)}
      onClose={onClose}
    >
      <Text>What is in {section}</Text>
    </SettingsShell>
  );
};

const isNarrow = () => window.innerWidth < 768;
// The page fades in, and until that has begun nothing in it is visible.
const opened = () => waitFor(() => expect(screen.getByRole('dialog', { name: 'Settings' })).toBeVisible());
const entry = (name: RegExp) => screen.getByRole('button', { name });

export const AList = meta.story({
  render: () => <Settings />,
  play: async ({ userEvent }) => {
    await opened();
    await userEvent.click(entry(/^Look/));
    await expect(await screen.findByText('What is in look')).toBeVisible();
    await expect(screen.getByText('Only for this device.')).toBeVisible();
    if (isNarrow()) {
      // One or the other, and the focus goes along.
      await expect(screen.queryByRole('searchbox')).toBeNull();
      const back = entry(/^All settings/);
      await waitFor(() => expect(back).toHaveFocus());
      await userEvent.click(back);
      await waitFor(() => expect(entry(/^Look/)).toHaveFocus());
      await expect(screen.queryByText('What is in look')).toBeNull();
    } else {
      await expect(entry(/^Look/)).toHaveAttribute('aria-current', 'page');
    }
    await userEvent.click(entry(/^Close/));
    await expect(onClose).toHaveBeenCalled();
  },
});

export const ASection = meta.story({
  render: () => <Settings section="people" isListed={false} />,
  play: async () => {
    await waitFor(() => expect(screen.getByText('What is in people')).toBeVisible());
    await expect(screen.getByText(/^For everyone in the graph\./)).toBeVisible();
  },
});

export const AChangeIsSaved = meta.story({
  render: () => <Settings section="people" isListed={false} outcome="saved" />,
  play: async () => {
    await waitFor(() => expect(screen.getByText('Saved')).toBeVisible());
    await expect(screen.getByText(/Changes are saved at once/)).toBeVisible();
  },
});

export const AChangeIsRefused = meta.story({
  render: () => <Settings section="people" isListed={false} outcome="failed" />,
  play: async () => {
    await waitFor(() => expect(screen.getByText('Not saved')).toBeVisible());
  },
});

export const Searching = meta.story({
  render: () => <Settings />,
  play: async ({ userEvent }) => {
    onClose.mockClear();
    await opened();
    const search = await screen.findByRole('searchbox', { name: 'Search settings' });
    await userEvent.type(search, 'dark');
    await expect(entry(/^Look ?Dark mode/)).toBeVisible();
    await expect(screen.queryByRole('button', { name: /^Profile/ })).toBeNull();
    await userEvent.type(search, 'xyz');
    await expect(screen.getByText('No setting has “darkxyz” in its name.')).toBeVisible();
    // The first Escape empties the field.
    await userEvent.type(search, '{Escape}');
    await expect(search).toHaveValue('');
    await expect(onClose).not.toHaveBeenCalled();
    await userEvent.type(search, 'comm{Enter}');
    await expect(await screen.findByText('What is in notifications')).toBeVisible();
  },
});
