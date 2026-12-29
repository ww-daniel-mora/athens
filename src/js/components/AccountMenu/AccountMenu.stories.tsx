import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { Box } from '@chakra-ui/react';
import { expect, fn, screen, userEvent, waitFor } from 'storybook/test';
import { AccountMenu, AccountMenuProps } from './AccountMenu';
import { PeopleOnPage } from './PeopleOnPage';

const meta = preview.meta({ component: AccountMenu });

const actions = {
  onPressPerson: fn(), onSettings: fn(), onToggleTheme: fn(), onHelp: fn(), onCopyLink: fn(),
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
    await userEvent.click(screen.getByRole('menuitemcheckbox', { name: /Dark theme/ }));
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
