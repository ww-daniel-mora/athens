import * as React from 'react';
import { Box, Flex, Text } from '@chakra-ui/react';
import { BellIcon, CalendarNowIcon, MenuIcon, SearchIcon } from '@/Icons/Icons';
import { LayoutContext } from '@/Layout/useLayoutState';

const HEIGHT = 'calc(56px + var(--safe-area-inset-bottom))';

export interface NavigationBarProps {
  /** Whether the screen shows today. */
  isToday?: boolean;
  unreadCount?: number;
  /** The badge's text; nothing for no badge. */
  unreadLabel?: string | null;
  onToday: () => void;
  onSearch: () => void;
  /** Leave out when the instance has no notifications. */
  onNotifications?: (() => void) | null;
  onMenu: () => void;
}

interface ItemProps {
  id: string;
  label: string;
  name?: string;
  icon: React.ElementType;
  active?: boolean;
  badge?: string | null;
  onClick: () => void;
}

const Item = ({ id, label, name = label, icon: Glyph, active = false, badge, onClick }: ItemProps) => (
  <Box
    as="button"
    // @ts-ignore: Box does not type the props of the element it renders
    type="button"
    data-item={id}
    aria-label={name}
    aria-current={active ? 'page' : undefined}
    onClick={onClick}
    position="relative"
    zIndex={0}
    flex="1"
    minWidth={0}
    alignSelf="stretch"
    display="flex"
    flexDirection="column"
    alignItems="center"
    paddingTop="8px"
    color={active ? 'foreground.primary' : 'foreground.secondary'}
    outline="none"
    // The pressed background and focus ring are painted inset, so that the
    // button itself stays the full size of its share of the bar.
    css={{
      WebkitTapHighlightColor: 'transparent',
      '&::before': { content: '""', position: 'absolute', inset: '3px 4px 4px', borderRadius: 'md', zIndex: -1 },
      '&:active': { color: 'foreground.primary' },
      '&:active::before': { bg: 'interaction.surface.active' },
      '&:focus-visible::before': { inset: '3px', boxShadow: 'focusInset' },
    }}
  >
    {active && (
      <Box
        aria-hidden
        position="absolute"
        top="4px"
        left="calc(50% - 28px)"
        width="56px"
        height="28px"
        borderRadius="md"
        bg="interaction.surface.hover"
        zIndex={-1}
      />
    )}
    <Glyph boxSize={5} />
    <Text
      as="span"
      aria-hidden
      marginTop="6px"
      fontSize="xs"
      lineHeight="16px"
      fontWeight={active ? 'bold' : 'medium'}
    >
      {label}
    </Text>
    {badge && (
      <Box
        as="span"
        aria-hidden
        className="navigation-badge"
        position="absolute"
        top="2px"
        left="calc(50% + 3px)"
        height="16px"
        minWidth="16px"
        paddingX="4px"
        borderRadius="sm"
        bg="gold"
        color="goldContrast"
        fontSize="2xs"
        fontWeight="semibold"
        lineHeight="16px"
      >
        {badge}
      </Box>
    )}
  </Box>
);

/**
 * The bar at the bottom of a narrow screen. While it is in the document, the
 * theme takes its height off --app-height, so that nothing scrolls or opens
 * underneath it.
 */
export const NavigationBar = (props: NavigationBarProps) => {
  return (
    <Flex
      as="nav"
      className="navigation-bar"
      aria-label="Main"
      position="fixed"
      left={0}
      right={0}
      bottom={0}
      // Over the page; the drawers, which come earlier with 2, stay over it.
      zIndex={1}
      height={HEIGHT}
      paddingBottom="var(--safe-area-inset-bottom)"
      paddingLeft="var(--safe-area-inset-left)"
      paddingRight="var(--safe-area-inset-right)"
      bg="background.upper"
      borderTopWidth="1px"
      borderTopStyle="solid"
      borderTopColor="separator.divider"
      userSelect="none"
      animation="fade-in 150ms ease-out"
    >
      <Item id="today" label="Today" icon={CalendarNowIcon} active={props.isToday} onClick={props.onToday} />
      <Item id="search" label="Search" icon={SearchIcon} onClick={props.onSearch} />
      {props.onNotifications && (
        <Item
          id="notifications"
          label="Notifications"
          name={props.unreadCount ? `Notifications, ${props.unreadCount} unread` : undefined}
          icon={BellIcon}
          badge={props.unreadLabel}
          onClick={props.onNotifications}
        />
      )}
      <Item id="menu" label="Menu" icon={MenuIcon} onClick={props.onMenu} />
    </Flex>
  );
};

/** The navigation bar whose Menu opens the left drawer of the layout. */
export const LayoutNavigationBar = (props: Omit<NavigationBarProps, 'onMenu'>) => {
  const { setMobileLeftDrawerOpen } = React.useContext(LayoutContext);
  return <NavigationBar {...props} onMenu={() => setMobileLeftDrawerOpen(true)} />;
};
