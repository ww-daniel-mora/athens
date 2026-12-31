import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { Box } from '@chakra-ui/react';
import { expect, fn, screen, userEvent, waitFor } from 'storybook/test';
import { AccountMenu, AccountMenuProps } from './AccountMenu';
import { PeopleOnPage } from './PeopleOnPage';
import { PhotosProvider } from '@/utils/SimpleAvatar';

const meta = preview.meta({ component: AccountMenu });

const actions = {
  onPressPerson: fn(), onSettings: fn(), onToggleTheme: fn(), onHelp: fn(),
};

const priya = { personId: 'a', username: 'Priya', color: '#0071DA', pageTitle: 'Launch plan', isOnThisPage: true };
const sam = { personId: 'b', username: 'Sam', color: '#009E23', pageTitle: 'Hiring' };
const lee = { personId: 'c', username: 'Lee', color: '#A66B12' };

const menu = (props: Partial<AccountMenuProps>) => (
  <Box width="15rem" pt="32rem">
    <AccountMenu
      name="Ada"
      color="#611A58"
      settingsKeys="Ctrl+,"
      version="3.0.0"
      problemUrl="https://example.com/problem"
      changesUrl="https://example.com/changes"
      {...actions}
      {...props}
    />
  </Box>
);

const portrait = (sky: string, shirt: string) => 'data:image/svg+xml,' + encodeURIComponent(
  `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48"><rect width="48" height="48" fill="${sky}"/>`
  + `<circle cx="24" cy="19" r="9" fill="#C68863"/><circle cx="24" cy="48" r="18" fill="${shirt}"/></svg>`);

const photos = new Map([
  ['Ada', portrait('#BFD9EA', '#29434E')],
  ['Priya', portrait('#F0D9B5', '#7A3E48')],
  ['Sam', 'data:image/jpeg;base64,broken'],
]);

const open = async () => {
  await userEvent.click(screen.getByTestId('account-menu'));
  await waitFor(() => expect(screen.getByRole('menuitem', { name: 'Help' })).toBeVisible());
};

export const Closed = meta.story({ render: () => menu({}) });

export const Alone = meta.story({
  render: () => menu({}),
  play: async () => {
    await open();
    await expect(screen.getByTestId('account-menu')).toHaveTextContent('Nobody else is here');
    await expect(screen.getByRole('menuitem', { name: 'Report a problem' })).toHaveAttribute('href', 'https://example.com/problem');
    await userEvent.click(screen.getByRole('menuitemcheckbox', { name: /Dark mode/ }));
    await expect(actions.onToggleTheme).toHaveBeenCalled();
  },
});

export const WithOthers = meta.story({
  render: () => menu({ others: [priya, sam, lee] }),
  play: async () => {
    await open();
    await expect(screen.getByTestId('account-menu')).toHaveTextContent('3 others are here');
    await expect(screen.getByRole('menuitem', { name: /Lee/ })).toHaveAttribute('aria-disabled', 'true');
    await userEvent.click(screen.getByRole('menuitem', { name: /Sam/ }));
    await expect(actions.onPressPerson).toHaveBeenCalledWith('b');
  },
});

export const WithPhotos = meta.story({
  render: () => <PhotosProvider photos={photos}>{menu({ others: [priya, sam, lee] })}</PhotosProvider>,
  play: async () => {
    await open();
    await expect(await screen.findAllByRole('img', { name: 'Ada' })).not.toHaveLength(0);
    await expect(screen.getByRole('menuitem', { name: /Sam/ })).toHaveTextContent('S');
  },
});

export const InTwoWindows = meta.story({
  render: () => menu({ others: [{ ...priya, username: 'Ada' }] }),
  play: async () => {
    await expect(screen.getByTestId('account-menu')).toHaveTextContent('Open in 2 windows');
  },
});

export const Offline = meta.story({
  render: () => menu({ isOffline: true, others: [priya] }),
  play: async () => {
    await expect(screen.getByTestId('account-menu')).toHaveTextContent('No connection');
  },
});

export const LongName = meta.story({
  render: () => menu({ name: 'Wolfeschlegelsteinhausenbergerdorff the Third', others: [priya] }),
});

export const OnThePage = meta.story({
  render: () => <PeopleOnPage people={[priya, sam]} onPressPerson={actions.onPressPerson} />,
  play: async () => {
    await userEvent.click(screen.getByRole('button', { name: 'Priya is on this page' }));
    await expect(actions.onPressPerson).toHaveBeenCalledWith('a');
  },
});
