import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { Box, Button } from '@chakra-ui/react';
import { expect, fn, screen, userEvent, waitFor, within } from 'storybook/test';
import { AllPagesIcon, GraphIcon } from '@/Icons/Icons';
import { LayoutContext } from '@/Layout/useLayoutState';
import { PhotosProvider } from '@/utils/SimpleAvatar';
import { Door } from './Door';
import { DoorMenu } from './DoorMenu';
import { MainMenu, MainMenuProps } from './MainMenu';
import { Graph } from './GraphSwitcher';
import { MenuList } from './MenuList';
import { PeopleOnPage } from './PeopleOnPage';

const meta = preview.meta({
  component: MainMenu,
  // The rule reads the letter on the tile of a graph as part of its name.
  parameters: { a11y: { config: { rules: [{ id: 'label-content-name-mismatch', enabled: false }] } } },
});

const onOpenGraph = fn();
const onToggleTheme = fn();
const onPressPerson = fn();
const onCopyLink = fn();
const onPages = fn();

const garden: Graph = { uid: 'a', name: 'Elm Street Garden', color: 'green', people: '4 people', address: '/', 'here?': true };
const others: Graph[] = [
  { uid: 'b', name: 'Diary', color: 'purple', people: 'Only you', address: '/g/b/' },
  { uid: 'c', name: 'The very long name of a graph about gardens and houses', color: 'red', people: 'You and Ann', address: '/g/c/' },
];
const many: Graph[] = ['Work', 'Recipes', 'Travel', 'Band', 'Allotment'].map((name, i) => (
  { uid: name, name, color: (['blue', 'red', 'teal', 'brown', 'green'] as const)[i], people: 'Only you', address: `/g/${name}/` }));

const priya = { personId: 'p', username: 'Priya', color: '#0071DA', pageTitle: 'Launch plan' };
const sam = { personId: 's', username: 'Sam', color: '#009E23', pageTitle: 'Hiring' };

const Shortcuts = ({ name = 'Shortcuts', titles = ['Planting calendar', 'Tomatoes', 'Compost', 'Seeds', 'Tools', 'Neighbours'] }) => {
  const [isUnfolded, setUnfolded] = React.useState(false);
  return (
    <MenuList title={name} count={titles.length} isLonger={titles.length > 4} isUnfolded={isUnfolded} onToggle={() => setUnfolded(!isUnfolded)}>
      {titles.slice(0, isUnfolded ? undefined : 4).map(title => (
        <Button key={title} variant="ghost" display="flex" width="100%" justifyContent="flex-start" data-closes>{title}</Button>
      ))}
    </MenuList>
  );
};

const menu = (props: Partial<MainMenuProps> = {}) => (
  <MainMenu
    graphs={[garden]}
    ways={[
      { id: 'map', name: 'Graph view', icon: GraphIcon, onGo: fn() },
      { id: 'pages', name: 'All Pages', icon: AllPagesIcon, isHere: true, onGo: onPages },
    ]}
    lists={<Shortcuts />}
    me="Maya"
    settingsKeys="Ctrl+,"
    onOpenGraph={onOpenGraph}
    onNewGraph={fn()}
    onSettings={fn()}
    onToggleTheme={onToggleTheme}
    onHelp={fn()}
    onPressPerson={onPressPerson}
    onCopyLink={onCopyLink}
    {...props}
  />
);

const sheet = (width: string, props?: Partial<MainMenuProps>) => (
  <Box className="chakra-theme menu-letters menu-surface" width={width} display="flex" flexDirection="column" maxHeight="40rem" paddingTop={3}>{menu(props)}</Box>
);

export const OneGraph = meta.story({
  render: () => sheet('24rem'),
  play: async ({ canvas }) => {
    await expect(canvas.getByRole('button', { name: 'All Pages' })).toHaveAttribute('aria-current', 'page');
    await expect(canvas.queryByRole('button', { name: 'Seeds' })).toBeVisible();
    await expect(canvas.queryByRole('button', { name: 'Tools' })).toBeNull();
    await userEvent.click(canvas.getByRole('button', { name: /^Shortcuts/ }));
    await expect(canvas.getByRole('button', { name: 'Tools' })).toBeVisible();
    await userEvent.click(canvas.getByRole('button', { name: 'Dark mode' }));
    await expect(onToggleTheme).toHaveBeenCalled();
    await userEvent.click(canvas.getByRole('button', { name: 'Copy link to Elm Street Garden' }));
    await expect(onCopyLink).toHaveBeenCalled();
  },
});

export const SomeGraphsAndPeople = meta.story({
  render: () => sheet('24rem', { graphs: [garden, ...others], others: [priya, sam] }),
  play: async ({ canvas }) => {
    await expect(canvas.getByTestId('graph-row')).toHaveTextContent('4 people, Priya and Sam are here');
    await userEvent.click(canvas.getByRole('button', { name: 'Sam is on Hiring' }));
    await expect(onPressPerson).toHaveBeenCalledWith('s');
    await userEvent.click(canvas.getByRole('button', { name: /^Graph: Elm Street Garden/ }));
    const graphs = within(await screen.findByRole('menu', { name: 'Graphs' }));
    await expect(graphs.getByRole('menuitem', { name: /Elm Street Garden/ })).toHaveAttribute('aria-current', 'true');
    await userEvent.click(graphs.getByRole('menuitem', { name: /Diary/ }));
    await expect(onOpenGraph).toHaveBeenCalledWith('/g/b/');
  },
});

const portrait = 'data:image/svg+xml,' + encodeURIComponent(
  '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48"><rect width="48" height="48" fill="#F0D9B5"/>'
  + '<circle cx="24" cy="19" r="9" fill="#C68863"/><circle cx="24" cy="48" r="18" fill="#7A3E48"/></svg>');
const photos = new Map([['Priya', portrait], ['Sam', 'data:image/jpeg;base64,broken']]);

export const WithPhotos = meta.story({
  render: () => <PhotosProvider photos={photos}>{sheet('24rem', { others: [priya, sam] })}</PhotosProvider>,
  play: async ({ canvas }) => {
    await expect(await canvas.findByRole('img', { name: 'Priya' })).toBeInTheDocument();
    await expect(canvas.getByRole('button', { name: 'Sam is on Hiring' })).toHaveTextContent('S');
  },
});

export const ManyGraphs = meta.story({
  render: () => sheet('24rem', { graphs: [garden, ...others, ...many] }),
  play: async ({ canvas }) => {
    await userEvent.click(canvas.getByRole('button', { name: /^Graph: / }));
    const graphs = within(await screen.findByRole('menu', { name: 'Graphs' }));
    await waitFor(() => expect(graphs.getByRole('menuitem', { name: 'New graph' })).toBeVisible());
    await expect(graphs.getAllByRole('menuitem')).toHaveLength(9);
  },
});

/** The menu that stands open at the left. */
export const Slim = meta.story({ render: () => sheet('17rem', { graphs: [garden, ...others] }) });

export const Wide = meta.story({ render: () => sheet('36rem', { isWide: true, lists: <><Shortcuts /><Shortcuts name="My tasks" titles={['Water the beds']} /></> }) });

export const NoConnection = meta.story({
  render: () => sheet('24rem', { isOffline: true, others: [priya] }),
  play: async ({ canvas }) => {
    await expect(canvas.getByTestId('graph-row')).toHaveTextContent('No connection');
  },
});

export const AtItsDoor = meta.story({
  render: () => (
    <LayoutContext.Provider value={{ currentRouteKey: '/' }}>
      <Box minHeight="40rem"><DoorMenu shape="line" graph={garden}>{menu()}</DoorMenu></Box>
    </LayoutContext.Provider>
  ),
  play: async ({ canvas }) => {
    const door = canvas.getByRole('button', { name: 'Menu, Elm Street Garden' });
    await userEvent.click(door);
    await waitFor(() => expect(screen.getByRole('button', { name: 'All Pages' })).toBeVisible());
    await expect(door).toHaveAttribute('aria-expanded', 'true');
    // Going somewhere closes it.
    await userEvent.click(screen.getByRole('button', { name: 'All Pages' }));
    await expect(onPages).toHaveBeenCalled();
    await waitFor(() => expect(screen.queryByRole('button', { name: 'All Pages' })).toBeNull());
  },
});

export const DoorOfALongName = meta.story({ render: () => <Box width="10rem" display="flex"><Door isOpen={false} graph={others[1]} /></Box> });

export const OnThisPage = meta.story({
  render: () => <PeopleOnPage people={[priya, sam]} onPressPerson={onPressPerson} />,
  play: async ({ canvas }) => {
    await userEvent.click(canvas.getByRole('button', { name: 'Priya is on this page' }));
    await expect(onPressPerson).toHaveBeenCalledWith('p');
  },
});
