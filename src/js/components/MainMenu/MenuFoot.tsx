import * as React from 'react';
import { Grid, Separator } from '@chakra-ui/react';
import { HelpIcon, MoonIcon, SettingsIcon } from '@/Icons/Icons';
import { MenuTile } from './MenuTile';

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
  isThemeDark?: boolean;
  /** The keys that open Settings, as the user reads them. */
  settingsKeys?: string;
  /** Whether the menu is so wide that four tiles fit a row. */
  isWide?: boolean;
  onSettings(): void;
  onToggleTheme(): void;
  onHelp(): void;
}

/**
 * What stays in the same place at the foot of the menu: the places of the graph, and what is
 * about Athens. Pressing what has `data-closes` closes the menu.
 */
export const MenuFoot = (props: MenuFootProps) => {
  const { ways = [], isThemeDark = false, settingsKeys, isWide = false } = props;
  const columns = Math.min(ways.length, isWide ? 4 : 2);
  return (
    <Grid gap={2} flexShrink={0} className="menu-foot" css={{ containerType: 'inline-size', containerName: 'main-menu' }}>
      {ways.length > 0 && (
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
        </Grid>
      )}
      {ways.length > 0 && <Separator borderColor="separator.divider" />}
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
