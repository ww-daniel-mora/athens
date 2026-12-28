import * as React from 'react';
import { Box, Flex, Text } from '@chakra-ui/react';
import { BellIcon, CalendarNowIcon, MenuIcon, SearchIcon } from '@/Icons/Icons';
import { DictationStage, dictationButton } from '@/Dictation/dictationButton';
import { LayoutContext } from '@/Layout/useLayoutState';
import { insetPress } from '@/utils/insetPress';

export interface NavigationBarProps {
  /** Whether the screen shows today. */
  isToday?: boolean;
  /** The accessible name of the notifications button. */
  notificationsName?: string;
  /** The badge's text; nothing for no badge. */
  unreadLabel?: string | null;
  onToday: () => void;
  onSearch: () => void;
  /** Leave out when the instance has no notifications. */
  onNotifications?: (() => void) | null;
  onMenu: () => void;
  /** What the microphone button shows. Leave out when there is no dictation. */
  dictation?: DictationStage | null;
  onDictate?: () => void;
}

interface ItemProps {
  id: string;
  label: string;
  name?: string;
  icon: React.ElementType;
  active?: boolean;
  badge?: string | null;
  disabled?: boolean;
  iconColor?: string;
  onClick?: () => void;
}

const Item = ({ id, label, name = label, icon: Glyph, active = false, badge, disabled = false, iconColor, onClick }: ItemProps) => (
  <Box
    as="button"
    // @ts-ignore: Box does not type the props of the element it renders
    type="button"
    data-item={id}
    aria-label={name}
    aria-current={active ? 'page' : undefined}
    aria-disabled={disabled || undefined}
    onClick={disabled ? undefined : onClick}
    position="relative"
    zIndex={0}
    // Five of the same width do not fit a narrow phone: "Notifications" is too long.
    flex="1 1 auto"
    minWidth={0}
    alignSelf="stretch"
    display="flex"
    flexDirection="column"
    alignItems="center"
    paddingTop="8px"
    color={disabled ? 'foreground.tertiary' : active ? 'foreground.primary' : 'foreground.secondary'}
    outline="none"
    _active={{ color: 'foreground.primary' }}
    css={insetPress('3px 4px 4px')}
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
    <Glyph boxSize={5} color={iconColor} />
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
 * The bar at the bottom of a narrow screen. See --bottom-bar-height in the theme
 * for how the page makes room for it.
 */
export const NavigationBar = (props: NavigationBarProps) => {
  const dictation = props.dictation && dictationButton(props.dictation);
  return (
    <Flex
      as="nav"
      // The theme and useVisualViewport find the bar by these.
      className="bottom-bar navigation-bar"
      aria-label="Main"
      position="fixed"
      left={0}
      right={0}
      bottom={0}
      // Over the page; the drawers, which come earlier with 2, stay over it.
      zIndex={1}
      height="var(--navigation-bar-height)"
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
      {dictation && (
        <Item
          id="dictate"
          label={dictation.label}
          name={dictation.name}
          icon={dictation.Icon}
          iconColor={dictation.color}
          disabled={dictation.disabled}
          onClick={props.onDictate}
        />
      )}
      {props.onNotifications && (
        <Item
          id="notifications"
          label="Notifications"
          name={props.notificationsName}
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
