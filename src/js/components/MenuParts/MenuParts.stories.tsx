import * as React from 'react';
import { Box, Flex } from '@chakra-ui/react';
import { expect, fn, userEvent, waitFor, within } from 'storybook/test';
import preview from '../../../../.storybook/preview';
import { DictateButton } from '@/AppToolbar/PageTools';
import { BellIcon, BookmarkIcon, CalendarNowIcon, GraphIcon, SearchIcon } from '@/Icons/Icons';
import { LayoutContext } from '@/Layout/useLayoutState';
import { PartButton } from './PartButton';
import { PartsBar } from './PartsBar';
import { PartsMenu } from './PartsMenu';
import { Tabs } from './Tabs';

const meta = preview.meta({
  title: 'Sections/MenuParts',
  decorators: [Story => (
    <LayoutContext.Provider value={{ currentRouteKey: '/' }}>
      <Box minHeight="22rem" position="relative"><Story /></Box>
    </LayoutContext.Provider>
  )],
});

const dictate = fn();

export const Bar = meta.story({
  render: () => (
    <PartsBar>
      <PartButton shape="bar" word="Today" icon={CalendarNowIcon} isHere />
      <PartButton shape="bar" word="Search" icon={SearchIcon} />
      <DictateButton shape="bar" stage="none" onClick={dictate} />
      <PartButton shape="bar" word="Notifications" name="Notifications, 3 unread" icon={BellIcon} badge="3" />
      <PartsMenu shape="bar" word="Shortcuts" icon={BookmarkIcon}>
        <PartButton shape="line" word="Graph view" icon={GraphIcon} />
      </PartsMenu>
    </PartsBar>
  ),
  play: async ({ canvasElement }) => {
    const canvas = within(canvasElement);
    await expect(canvas.getByRole('button', { name: 'Today' })).toHaveAttribute('aria-current', 'page');
    await userEvent.click(canvas.getByRole('button', { name: 'Dictate' }));
    await expect(dictate).toHaveBeenCalled();
    const screen = within(document.body);
    await expect(screen.queryByRole('button', { name: 'Graph view' })).toBeNull();
    await userEvent.click(canvas.getByRole('button', { name: 'Shortcuts' }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Graph view' })).toBeVisible());
    await userEvent.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Graph view' })).toBeNull());
  },
});

const pages = ['Welcome', 'Launch plan', 'Hiring', 'A page with a very long name that has no room in a tab', 'Reading list',
  'Garden', 'Recipes', 'Travel'].map(title => ({ title, isUnread: title === 'Hiring' }));
const open = fn();

export const TabsThatDoNotFit = meta.story({
  render: () => (
    <Flex className="chakra-theme menu-letters menu-surface" height="2.5rem" width="30rem">
      <Tabs label="Shortcuts" pages={pages} here="Travel" onOpen={open} />
    </Flex>
  ),
  play: async ({ canvasElement }) => {
    const canvas = within(canvasElement);
    // The open page is in sight, though it is the last.
    const here = canvas.getByRole('button', { name: 'Travel' });
    const line = canvas.getByRole('navigation', { name: 'Shortcuts' }).getBoundingClientRect();
    await waitFor(() => expect(here.getBoundingClientRect().right).toBeLessThanOrEqual(line.right + 1));
    await userEvent.click(canvas.getByRole('button', { name: 'Reading list' }));
    await expect(open).toHaveBeenCalledWith('Reading list', expect.anything());
  },
});
