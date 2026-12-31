import * as React from 'react';
import { Grid, Separator } from '@chakra-ui/react';
import { HelpIcon, MoonIcon, PlusIcon, SettingsIcon } from '@/Icons/Icons';
import { GraphColor, GraphTile } from '@/Graphs/GraphTile';
import { MenuTile } from './MenuTile';

export interface Graph {
  uid: string;
  name: string;
  color: GraphColor;
  /** Words for who is in it. */
  people: string;
  address: string;
  /** Whether it is the one that is open. */
  'here?'?: boolean;
}

/** A place of the open graph, such as the list of all pages. */
export interface Way {
  id: string;
  name: string;
  icon: React.ElementType;
  isHere?: boolean;
  onGo(): void;
}

export interface MenuFootProps {
  ways?: Way[];
  graphs: Graph[];
  isThemeDark?: boolean;
  /** The keys that open Settings, as the user reads them. */
  settingsKeys?: string;
  /** Whether the menu is so wide that four tiles fit a row. */
  isWide?: boolean;
  onOpenGraph(address: string): void;
  onNewGraph(): void;
  onSettings(): void;
  onToggleTheme(): void;
  onHelp(): void;
}

/** More graphs than this are shown by tile and name alone. */
const ROOM = 3;

/**
 * What stays in the same place at the foot of the menu: the places of the graph, the other
 * graphs, and what is about Athens. Pressing what has `data-closes` closes the menu.
 */
export const MenuFoot = (props: MenuFootProps) => {
  const { ways = [], graphs, isThemeDark = false, settingsKeys, isWide = false } = props;
  const others = graphs.filter(graph => !graph['here?']);
  const isCrowded = others.length > ROOM;
  const columns = isWide ? 4 : 2;
  const newGraph = <MenuTile lead={<PlusIcon />} name={isCrowded ? 'New' : 'New graph'} aria-label="New graph" isUpright={isCrowded} data-closes onClick={props.onNewGraph} />;
  return (
    <Grid gap={2} flexShrink={0} className="menu-foot" css={{ containerType: 'inline-size', containerName: 'main-menu' }}>
      <Grid gap={2} gridTemplateColumns={`repeat(${columns}, minmax(0, 1fr))`}>
        {ways.map(({ id, name, icon: Icon, isHere, onGo }) => (
          <MenuTile
            key={id}
            data-way={id}
            data-closes
            lead={<Icon />}
            name={name}
            isOn={isHere}
            aria-current={isHere ? 'page' : undefined}
            onClick={onGo}
          />
        ))}
        {!isCrowded && others.map(({ uid, name, color, people, address }) => (
          <MenuTile
            key={uid}
            data-graph={uid}
            data-closes
            lead={<GraphTile name={name} color={color} size={26} />}
            name={name}
            note={people}
            onClick={() => props.onOpenGraph(address)}
          />
        ))}
        {!isCrowded && newGraph}
      </Grid>
      {isCrowded && (
        // Two rows and the top of a third, which says that there is more.
        <Grid gap={2} gridTemplateColumns="repeat(4, minmax(0, 1fr))" maxHeight="9.5rem" overflowY="auto" overscrollBehavior="contain">
          {others.map(({ uid, name, color, address }) => (
            <MenuTile
              key={uid}
              data-graph={uid}
              data-closes
              isUpright
              title={name}
              lead={<GraphTile name={name} color={color} size={26} />}
              name={name}
              onClick={() => props.onOpenGraph(address)}
            />
          ))}
          {newGraph}
        </Grid>
      )}
      <Separator borderColor="separator.divider" />
      <Grid gap={2} gridTemplateColumns="repeat(3, minmax(0, 1fr))">
        <MenuTile
          isUpright="narrow"
          lead={<SettingsIcon />}
          name="Settings"
          title={settingsKeys && `Settings (${settingsKeys})`}
          data-closes
          onClick={props.onSettings}
        />
        <MenuTile isUpright="narrow" lead={<MoonIcon />} name="Dark mode" isOn={isThemeDark} aria-pressed={isThemeDark} onClick={props.onToggleTheme} />
        <MenuTile isUpright="narrow" lead={<HelpIcon />} name="Help" data-closes onClick={props.onHelp} />
      </Grid>
    </Grid>
  );
};
