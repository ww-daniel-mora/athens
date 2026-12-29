import * as React from 'react';
import { Button, Menu, Portal, Text } from '@chakra-ui/react';
import { ChatBubbleIcon, ChevronUpIcon, ContrastIcon, HelpIcon, LinkIcon, SettingsIcon, TimeNowIcon } from '@/Icons/Icons';
import { usePointerCoarse } from '@/hooks/usePointerCoarse';
import { SimpleAvatar } from '@/utils/SimpleAvatar';
import { MenuRow } from '@/MenuRow/MenuRow';

/** Someone who has this graph open in some window. */
export interface PersonHere {
  personId: string;
  username: string;
  color?: string;
  pageTitle?: string;
  isOnThisPage?: boolean;
}

export interface AccountMenuProps {
  name: string;
  color?: string;
  /** Shows the picture alone, for where a name has no room. */
  isCompact?: boolean;
  /** The other windows that have the graph open. */
  others?: PersonHere[];
  /** Whether the connection with the server is lost. */
  isOffline?: boolean;
  isThemeDark?: boolean;
  /** The keys that open Settings, as the user reads them. */
  settingsKeys?: string;
  version?: string;
  problemUrl: string;
  changesUrl: string;
  onPressPerson(personId: string): void;
  onSettings(): void;
  onToggleTheme(): void;
  onHelp(): void;
  /** Leave out when the graph has no address of its own. */
  onCopyLink?(): void;
}

/** Who else is here, in a few words. `name` is the person who reads them. */
export const whoIsHere = (name: string, others: PersonHere[] = []) => {
  const names = [...new Set(others.map(other => other.username))].filter(other => other !== name);
  if (names.length === 0) {
    return others.length === 0 ? 'Nobody else is here' : `Open in ${others.length + 1} windows`;
  }
  return names.length === 1 ? `${names[0]} is here too` : `${names.length} others are here`;
};

/** The name of the person at the bottom of the left menu, with the menu of what is theirs. */
export const AccountMenu = (props: AccountMenuProps) => {
  const { name, color, isCompact = false, others = [], isOffline = false, isThemeDark = false, settingsKeys, version } = props;
  const isTouch = usePointerCoarse();
  const note = isOffline ? 'No connection' : whoIsHere(name, others);
  const picture = <SimpleAvatar name={name} bg={color} size="xs" className="account-avatar" />;
  return (
    <Menu.Root positioning={isCompact ? { placement: 'bottom-end' } : { placement: 'top-start', sameWidth: true }}>
      <Menu.Trigger asChild>
        <Button
          variant="ghost"
          width={isCompact ? 'auto' : '100%'}
          minWidth={0}
          flexShrink={0}
          height="auto"
          py={1}
          px={2}
          {...(isCompact && { 'aria-label': `${name}, ${note}`, title: `${name}\n${note}` })}
          justifyContent="flex-start"
          textAlign="start"
          data-testid="account-menu"
        >
          {isCompact ? picture : (
            <MenuRow lead={picture} name={name} note={note} end={<ChevronUpIcon color="foreground.secondary" />} />
          )}
        </Button>
      </Menu.Trigger>
      <Portal>
        <Menu.Positioner>
          <Menu.Content>
            {others.length > 0 && (
              <>
                {others.map(person => (
                  <Menu.Item
                    key={person.personId}
                    value={person.personId}
                    disabled={!person.pageTitle}
                    onClick={() => props.onPressPerson(person.personId)}
                  >
                    <MenuRow
                      lead={<SimpleAvatar name={person.username} bg={person.color} size="2xs" />}
                      name={person.username}
                      note={person.isOnThisPage ? 'On this page' : person.pageTitle ?? 'On no page'}
                    />
                  </Menu.Item>
                ))}
                <Menu.Separator />
              </>
            )}
            <Menu.Item value="settings" onClick={props.onSettings}>
              <SettingsIcon />
              Settings
              {settingsKeys && !isTouch && <Menu.ItemCommand>{settingsKeys}</Menu.ItemCommand>}
            </Menu.Item>
            <Menu.CheckboxItem
              value="dark-theme"
              checked={isThemeDark}
              onCheckedChange={props.onToggleTheme}
              // Chakra makes room at the start for its mark. This one is at the end.
              ps="3"
            >
              <ContrastIcon />
              Dark mode
              <Text as="span" aria-hidden marginStart="auto" ps={4} color="foreground.secondary">
                {isThemeDark ? 'On' : 'Off'}
              </Text>
            </Menu.CheckboxItem>
            <Menu.Item value="help" onClick={props.onHelp}>
              <HelpIcon />
              Help
            </Menu.Item>
            {props.onCopyLink && (
              <Menu.Item value="copy-link" onClick={props.onCopyLink}>
                <LinkIcon />
                Copy link to workspace
              </Menu.Item>
            )}
            <Menu.Separator />
            <Menu.Item value="problem" asChild>
              <a href={props.problemUrl} target="_blank" rel="noreferrer">
                <ChatBubbleIcon />
                Report a problem
              </a>
            </Menu.Item>
            <Menu.Item value="changes" asChild>
              <a href={props.changesUrl} target="_blank" rel="noreferrer">
                <TimeNowIcon />
                What is new in Athens
                {version && <Menu.ItemCommand className="athens-version">{version}</Menu.ItemCommand>}
              </a>
            </Menu.Item>
          </Menu.Content>
        </Menu.Positioner>
      </Portal>
    </Menu.Root>
  );
};
