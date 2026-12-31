import * as React from 'react';
import { Box, Flex, Text } from '@chakra-ui/react';
import { BellIcon, CalendarNowIcon, SearchIcon } from '@/Icons/Icons';
import { DictationStage, dictationButton } from '@/Dictation/dictationButton';
import { LayoutContext } from '@/Layout/useLayoutState';
import { insetPress } from '@/utils/insetPress';
import { Door, DoorProps } from '@/MainMenu/Door';
import { BarSheet } from './BarSheet';
import { useHeld } from './useHeld';

type Sheet = 'menu' | 'notifications';

export interface NavigationBarProps {
  graph?: DoorProps['graph'];
  /** Which sheet is open on the bar. */
  sheet?: Sheet | null;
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
  /** For a button of a sheet: whether that is open. */
  isOpen?: boolean;
  badge?: string | null;
  disabled?: boolean;
  iconColor?: string;
  /** Whether the label is on screen. It is always in the name. */
  word: boolean;
  onClick?: () => void;
}

// The gray of a label is black or white that lets half of the bar through, so strokes that
// cross would show a darker dot. The whole icon lets it through instead.
const evenStrokes = {
  '@supports (color: rgb(from currentcolor r g b / 1))': {
    stroke: 'rgb(from currentcolor r g b / 1)',
    opacity: 0.8,
  },
};

const Item = ({ id, label, name = label, icon: Glyph, active = false, isOpen, badge, disabled = false, iconColor, word, onClick }: ItemProps) => (
  <Box
    as="button"
    // @ts-ignore: Box does not type the props of the element it renders
    type="button"
    data-item={id}
    aria-label={name}
    aria-current={active ? 'page' : undefined}
    aria-expanded={isOpen}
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
    paddingTop={word ? '6px' : '12px'}
    color={disabled ? 'foreground.tertiary' : active || isOpen ? 'foreground.primary' : 'foreground.secondary'}
    outline="none"
    _active={{ color: 'foreground.primary' }}
    css={insetPress('3px 4px 4px')}
  >
    {(active || isOpen) && (
      <Box
        aria-hidden
        position="absolute"
        top={word ? '4px' : '6px'}
        left="50%"
        transform="translateX(-50%)"
        width="min(56px, 100% - 8px)"
        height={word ? '28px' : '36px'}
        borderRadius="md"
        bg="interaction.surface.hover"
        zIndex={-1}
      />
    )}
    <Glyph boxSize={6} color={iconColor} css={!active && !iconColor && !disabled ? evenStrokes : undefined} />
    {word && (
      <Text
        as="span"
        aria-hidden
        marginTop="4px"
        fontSize="xs"
        lineHeight="16px"
        whiteSpace="nowrap"
        fontWeight={active ? 'bold' : 'medium'}
      >
        {label}
      </Text>
    )}
    {badge && (
      <Box
        as="span"
        aria-hidden
        position="absolute"
        top={word ? '2px' : '7px'}
        left="calc(50% + 4px)"
        height="16px"
        minWidth="16px"
        paddingX="4px"
        borderRadius="sm"
        bg="badge"
        color="badgeContrast"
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
 * The bar at the bottom of a narrow screen: icons, and at the right the button of the menu. The words of the icons
 * show while a sheet is open and while a finger is held on one. See --bottom-bar-height in the theme for how the page
 * makes room for it.
 */
export const NavigationBar = (props: NavigationBarProps) => {
  const { sheet } = props;
  const dictation = props.dictation && dictationButton(props.dictation);
  const { isHeld, handlers } = useHeld();
  const word = isHeld || !!sheet;
  return (
    <Flex
      as="nav"
      // The theme and useVisualViewport find the bar by these.
      className="bottom-bar chakra-theme menu-letters menu-surface navigation-bar"
      aria-label="Main"
      position="fixed"
      left={0}
      right={0}
      bottom={0}
      // Over the page, and under what covers all of it.
      zIndex={1}
      alignItems="center"
      // The words cover a little of the page, which does not move.
      height={word ? 'var(--bar-with-words)' : 'var(--navigation-bar-height)'}
      paddingBottom="var(--safe-area-inset-bottom)"
      paddingLeft="var(--safe-area-inset-left)"
      paddingRight="calc(var(--safe-area-inset-right) + 0.5rem)"
      borderTopWidth="1px"
      borderTopStyle="solid"
      borderTopColor="separator.divider"
      userSelect="none"
      touchAction="none"
      animation="fade-in 150ms ease-out"
    >
      <Flex flex="1 1 0" minWidth={0} alignSelf="stretch" {...handlers}>
        <Item word={word} id="today" label="Today" icon={CalendarNowIcon} active={props.isToday && !sheet} onClick={props.onToday} />
        <Item word={word} id="search" label="Search" icon={SearchIcon} onClick={props.onSearch} />
        {dictation && (
          <Item
            word={word}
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
            word={word}
            id="notifications"
            label="Notifications"
            name={props.notificationsName}
            icon={BellIcon}
            badge={props.unreadLabel}
            isOpen={sheet === 'notifications'}
            onClick={props.onNotifications}
          />
        )}
      </Flex>
      <Door
        graph={props.graph}
        isOpen={sheet === 'menu'}
        flex="0 1 auto"
        maxWidth="42%"
        marginInlineStart={1}
        onClick={props.onMenu}
      />
    </Flex>
  );
};

export interface LayoutNavigationBarProps extends Omit<NavigationBarProps, 'onMenu' | 'sheet' | 'onNotifications'> {
  isNotificationsOpen?: boolean;
  /** Shows or hides the notifications. Leave out when the instance has none. */
  onShowNotifications?: ((isShown: boolean) => void) | null;
  menu: React.ReactNode;
  notifications?: React.ReactNode;
}

/** The navigation bar with its one sheet, which shows the menu or the notifications. The button of what shows closes it. */
export const LayoutNavigationBar = ({ isNotificationsOpen = false, onShowNotifications, menu, notifications, ...props }: LayoutNavigationBarProps) => {
  const { isMenuOpen, setMenuOpen } = React.useContext(LayoutContext);
  const sheet: Sheet | null = isMenuOpen ? 'menu' : isNotificationsOpen ? 'notifications' : null;
  const show = (next: Sheet | null) => {
    // `isNotificationsOpen` comes a moment later. Until then the menu stays, so that the sheet does not close in between.
    if (next !== 'notifications') setMenuOpen(next === 'menu');
    if (isNotificationsOpen !== (next === 'notifications')) onShowNotifications?.(next === 'notifications');
  };
  React.useEffect(() => { if (isNotificationsOpen) setMenuOpen(false); }, [isNotificationsOpen]);
  const alone = (press?: () => void) => press && (() => { show(null); press(); });
  return (
    <>
      <NavigationBar
        {...props}
        sheet={sheet}
        onToday={alone(props.onToday)!}
        onSearch={alone(props.onSearch)!}
        onDictate={alone(props.onDictate)}
        onNotifications={onShowNotifications && (() => show(sheet === 'notifications' ? null : 'notifications'))}
        onMenu={() => show(sheet === 'menu' ? null : 'menu')}
      />
      <BarSheet open={!!sheet} onClose={() => show(null)} label={sheet === 'notifications' ? 'Notifications' : 'Menu'}>
        {sheet === 'notifications' ? notifications : menu}
      </BarSheet>
    </>
  );
};
