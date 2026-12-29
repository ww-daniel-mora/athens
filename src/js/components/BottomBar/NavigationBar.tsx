import * as React from 'react';
import { Box, Flex, Text } from '@chakra-ui/react';
import { BellIcon, CalendarNowIcon, ChevronDownIcon, EllipsisHorizontalIcon, MenuIcon, SearchIcon } from '@/Icons/Icons';
import { DictationStage, dictationButton } from '@/Dictation/dictationButton';
import { LayoutContext } from '@/Layout/useLayoutState';
import { insetPress } from '@/utils/insetPress';
import { useWords } from './useWords';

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

const Item = ({ id, label, name = label, icon: Glyph, active = false, badge, disabled = false, iconColor, word, onClick }: ItemProps) => (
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
    paddingTop={word ? '6px' : '12px'}
    color={disabled ? 'foreground.tertiary' : active ? 'foreground.primary' : 'foreground.secondary'}
    outline="none"
    _active={{ color: 'foreground.primary' }}
    css={insetPress('3px 4px 4px')}
  >
    {active && (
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
 * The bar at the bottom of a narrow screen: icons, and their words when asked for. See --bottom-bar-height in the theme
 * for how the page makes room for it.
 */
export const NavigationBar = (props: NavigationBarProps) => {
  const dictation = props.dictation && dictationButton(props.dictation);
  const { bar, word, stay, toggle, handlers } = useWords();
  return (
    <Flex
      ref={bar}
      {...handlers}
      as="nav"
      // The theme and useVisualViewport find the bar by these.
      className={`bottom-bar chakra-theme menu-letters menu-surface navigation-bar${stay ? ' has-words' : ''}`}
      aria-label="Main"
      position="fixed"
      left={0}
      right={0}
      bottom={0}
      // Over the page; the drawers, which come earlier with 2, stay over it.
      zIndex={1}
      // With words it is taller. Words that stay get room from the theme, and others cover a
      // little of the page, which does not move.
      height={word && !stay ? 'calc(var(--navigation-bar-height) + 8px)' : 'var(--navigation-bar-height)'}
      paddingBottom="var(--safe-area-inset-bottom)"
      paddingLeft="var(--safe-area-inset-left)"
      paddingRight="var(--safe-area-inset-right)"
      borderTopWidth="1px"
      borderTopStyle="solid"
      borderTopColor="separator.divider"
      userSelect="none"
      touchAction="none"
      animation="fade-in 150ms ease-out"
    >
      <Item word={word} id="today" label="Today" icon={CalendarNowIcon} active={props.isToday} onClick={props.onToday} />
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
          onClick={props.onNotifications}
        />
      )}
      <Item word={word} id="menu" label="Menu" icon={MenuIcon} onClick={props.onMenu} />
      <Box
        as="button"
        // @ts-ignore: Box does not type the props of the element it renders
        type="button"
        aria-label="Show words"
        aria-expanded={word}
        onClick={toggle}
        position="relative"
        zIndex={0}
        flex="0 0 48px"
        display="flex"
        alignItems="center"
        justifyContent="center"
        color="foreground.secondary"
        outline="none"
        css={insetPress('3px 4px 4px')}
      >
        {word ? <ChevronDownIcon boxSize={6} /> : <EllipsisHorizontalIcon boxSize={6} />}
      </Box>
    </Flex>
  );
};

/** The navigation bar whose Menu opens the left drawer of the layout. */
export const LayoutNavigationBar = (props: Omit<NavigationBarProps, 'onMenu'>) => {
  const { setMobileLeftDrawerOpen } = React.useContext(LayoutContext);
  return <NavigationBar {...props} onMenu={() => setMobileLeftDrawerOpen(true)} />;
};
