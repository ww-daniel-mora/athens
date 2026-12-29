import React from 'react';

import {
  RightSidebarIcon,
  MenuIcon,
  HelpIcon,
  ChatBubbleFillIcon,
  EllipsisHorizontalCircleIcon,
  ChatBubbleIcon,
} from '@/Icons/Icons';

import {
  Portal,
  Menu,
  Box,
  Flex,
  Spacer,
  IconButton,
  ButtonGroup,
  useMediaQuery,
  ButtonGroupProps,
} from '@chakra-ui/react';

import { AnimatePresence, motion } from 'framer-motion';
import { DictationStage, dictationButton } from '@/Dictation/dictationButton';
import { LayoutContext, layoutAnimationProps, layoutAnimationTransition } from "@/Layout/useLayoutState";
import { LocationIndicator } from './components/LocationIndicator';
import { reusableToast } from '@/utils/reusableToast';
import { toaster } from '@/utils/toaster';
import { SimpleTooltip } from '@/utils/SimpleTooltip';
import { ActionsListItem } from '@/utils/mapActionsToMenuList';

interface ToolbarButtonGroupProps extends ButtonGroupProps {
  key: string
}

const ToolbarButtonGroup = (props: ToolbarButtonGroupProps) => <ButtonGroup
  as={motion.div} variant="ghost" colorPalette="subtle" size="sm" {...props} />

export interface AppToolbarProps extends React.HTMLAttributes<HTMLDivElement> {
  /**
  * The application's current route
  */
  currentLocationName: string;
  /**
  * Whether the shortcuts sidebar is open
  */
  isLeftSidebarOpen: boolean;
  /**
  * Whether the reference sidebar is open
  */
  isRightSidebarOpen: boolean;
  /**
  * Whether the search/create command bar is open
  */
  isCommandBarOpen: boolean;
  /**
  * Whether the help dialog is open
  */
  isHelpOpen: boolean;
  /**
  * Whether the theme is set to dark mode
  */
  isThemeDark: boolean;
  /**
  * Whether comments should be shown
  */
  isShowComments: boolean;
  currentPageTitle?: string;
  /**
  * Actions shown in the current-location dropdown once you've scrolled past
  * the page title. Omit to keep the plain, non-interactive label.
  */
  locationActions?: ActionsListItem[];
  onClickComments(): void;
  // Main toolbar
  onPressCommandBar(): void;
  onPressDailyNotes(): void;
  onPressAllPages(): void;
  onPressGraph(): void;
  onPressHelp(): void;
  onPressThemeToggle(): void;
  onPressSettings(): void;
  onPressLeftSidebarToggle(): void;
  onPressRightSidebarToggle(): void;
  onPressNotification(): void;
  notificationPopover?: React.FC;
  /** Which graph is open. The first thing in the toolbar. */
  graphSwitcher?: React.ReactNode;
  presenceDetails?: React.FC;
  /** What the microphone button shows. Leave out when there is no dictation. */
  dictation?: DictationStage | null;
  /** The keys that do the same, as the user reads them. */
  dictationKeys?: string;
  onDictate?(): void;
}

const DictationToolbarButton = ({ stage, keys, onClick }: { stage: DictationStage; keys?: string; onClick?(): void }) => {
  const { name, color, disabled, Icon } = dictationButton(stage);
  return (
    <SimpleTooltip label={keys ? `${name} (${keys})` : name}>
      <IconButton
        className="dictation-button"
        aria-label={name}
        aria-disabled={disabled || undefined}
        data-active={color ? true : undefined}
        color={disabled ? 'foreground.tertiary' : color}
        // Taking the press keeps focus and the caret in the editor.
        onMouseDown={(e: React.MouseEvent) => e.preventDefault()}
        onClick={disabled ? undefined : onClick}
      >
        <Icon />
      </IconButton>
    </SimpleTooltip>
  );
};

const secondaryToolbarItems = (items) => {
  return <ToolbarButtonGroup key="secondary-items">
    {items.filter(x => !!x).map((item) => <SimpleTooltip label={item.label} key={item.label}>
      <IconButton key={item.label} aria-label={item.label} data-active={item.isActive || undefined} onClick={item.onClick}>
        {item.icon}
      </IconButton>
    </SimpleTooltip>)}
  </ToolbarButtonGroup>
}

// v3's Menu is a compound API (Root/Trigger/Positioner/Content/Item) - the old render-prop
// `{({isOpen}) => ...}` form (used only to reflect open state onto the trigger icon) has no
// direct replacement, since Menu.Root's open state isn't otherwise readable without a
// controlled `open`/`onOpenChange` pair, which this call site never needed before - dropped in
// favor of just letting the trigger use its default (unstyled-for-open) appearance.
const secondaryToolbarOverflowMenu = (items) => {
  return <Menu.Root>
    <Menu.Trigger asChild>
      <IconButton aria-label="More">
        <EllipsisHorizontalCircleIcon />
      </IconButton>
    </Menu.Trigger>
    <Portal>
      <Menu.Positioner>
        <Menu.Content>
          {items.filter(x => !!x).map((item) => (<Menu.Item
            key={item.label}
            value={item.label}
            onClick={item.onClick}
          >
            {item.icon}
            {item.label}
          </Menu.Item>
          ))}
        </Menu.Content>
      </Menu.Positioner>
    </Portal>
  </Menu.Root>
}

export const AppToolbar = (props: AppToolbarProps): React.ReactElement => {
  const {
    currentLocationName,
    currentPageTitle,
    locationActions,
    isThemeDark,
    isLeftSidebarOpen,
    isRightSidebarOpen,
    isShowComments,
    onClickComments: handleClickComments,
    onPressHelp: handlePressHelp,
    onPressThemeToggle: handlePressThemeToggle,
    onPressSettings: handlePressSettings,
    onPressLeftSidebarToggle: handlePressLeftSidebarToggle,
    onPressRightSidebarToggle: handlePressRightSidebarToggle,
    notificationPopover,
    presenceDetails,
  } = props;

  const [canShowFullSecondaryMenu] = useMediaQuery(['(min-width: 900px)']);
  const {
    toolbarRef,
    toolbarHeight,
    mainSidebarWidth,
    isScrolledPastTitle,
    isNarrowViewport,
    mobileRightDrawerOpen,
    setMobileRightDrawerOpen,
  } = React.useContext(LayoutContext);

  // On a narrow screen the right sidebar is a drawer, and opening it does not
  // change the saved setting of the docked one.
  const onPressRightSidebarToggle = isNarrowViewport
    ? () => setMobileRightDrawerOpen(!mobileRightDrawerOpen)
    : handlePressRightSidebarToggle;
  const isRightSidebarShown = isNarrowViewport ? mobileRightDrawerOpen : isRightSidebarOpen;
  const isLeftSidebarDocked = isLeftSidebarOpen && !isNarrowViewport;
  const commentsToggleToastRef = React.useRef(null);
  const shouldShowUnderlay = isScrolledPastTitle["mainContent"] || (isScrolledPastTitle["rightSidebar"] && isRightSidebarOpen);

  const secondaryTools = [
    handleClickComments && {
      label: isShowComments ? "Hide comments" : "Show comments",
      onClick: () => {
        if (isShowComments) {
          handleClickComments();
          // v3's toaster has no per-toast position override (position is fixed per-toaster at
          // creation, see components/utils/toaster.ts) - this toast now appears at the shared
          // toaster's placement instead of top-right, a known, accepted visual gap.
          reusableToast(toaster, commentsToggleToastRef, {
            title: "Comments hidden",
            type: "info",
            duration: 5000,
          });

        } else {
          handleClickComments();
          reusableToast(toaster, commentsToggleToastRef, {
            title: "Comments shown",
            duration: 5000,
          });

        }
      },
      icon: isShowComments ? <ChatBubbleFillIcon /> : <ChatBubbleIcon />
    },
    {
      label: "Help",
      onClick: handlePressHelp,
      icon: <HelpIcon />
    },
    {
      label: isRightSidebarShown ? 'Hide right sidebar' : 'Show right sidebar',
      onClick: onPressRightSidebarToggle,
      icon: <RightSidebarIcon />
    }
  ];


  const leftSidebarControls = (
    <>
      <Flex
        as={motion.div}
        key="leftSidebar tools"
        // Lines up with a docked sidebar.
        {...layoutAnimationProps(isLeftSidebarDocked ? mainSidebarWidth + "px" : "auto")}
        justifyContent="space-between"
        flexShrink={0}
      >

        {/* Left side */}
        <ToolbarButtonGroup
          key="left-sidebar-left-controls"
          pr={3}
          pl={4}
          alignItems="center"
          justifyContent="flex-start"
        >
          <IconButton
            aria-label={isLeftSidebarDocked ? "Hide navigation" : "Show navigation"}
            onClick={handlePressLeftSidebarToggle}
          >
            <MenuIcon />
          </IconButton>
          {props.graphSwitcher}
        </ToolbarButtonGroup>
      </Flex>
    </>
  );

  const rightToolbarControls = (
    <ToolbarButtonGroup
      alignItems="center"
      justifySelf="flex-end"
      key="extras"
      pr={3}
      flex="0 0 auto"
      display="flex"
      justifyContent="flex-end"
    >
      {presenceDetails}
      {/* Below md the navigation bar has the bell and the menu. */}
      {!isNarrowViewport && notificationPopover}
      {!isNarrowViewport && props.dictation && (
        <DictationToolbarButton stage={props.dictation} keys={props.dictationKeys} onClick={props.onDictate} />
      )}
      {canShowFullSecondaryMenu
        ? secondaryToolbarItems(secondaryTools)
        : secondaryToolbarOverflowMenu(secondaryTools)}
    </ToolbarButtonGroup>
  );

  const currentLocationTools = (
    <ToolbarButtonGroup
      key="location tools"
      alignItems="center"
      px={2}
      // On a phone a long title gives way, so the controls after it stay on screen.
      flex={isNarrowViewport ? "0 1 auto" : "0 0 auto"}
      {...(isNarrowViewport && { minWidth: 0, overflow: "hidden" })}
      display="flex"
      justifyContent="flex-start"
    >
      <LocationIndicator
        isVisible={isScrolledPastTitle["mainContent"]}
        currentLocationName={currentLocationName}
        actions={locationActions}
        uid={currentPageTitle}
      />
    </ToolbarButtonGroup>
  )

  const contentControls = (
    <ToolbarButtonGroup
      alignItems="center"
      key="content tools"
      px={1}
      // A zero basis on a phone: only the title above should give up width.
      flex={isNarrowViewport ? "1 1 0%" : "1 1 100%"}
      display="flex"
      justifyContent="center"
    />
  )

  const variants = {
    visible: {
      opacity: 1,
      transition: layoutAnimationTransition
    },
    isLeftSidebarOpen: {
      left: mainSidebarWidth,
      transition: layoutAnimationTransition
    },
  }

  return (
    <Flex
      flex={1}
      width="100vw"
      ref={toolbarRef}
      height={`calc(${toolbarHeight} + var(--safe-area-inset-top))`}
      pt="var(--safe-area-inset-top)"
      pl="var(--safe-area-inset-left)"
      pr="var(--safe-area-inset-right)"
      alignItems="center"
      position="fixed"
      inset={0}
      zIndex={2}
      bottom="auto"
      className="toolbar"
      // It lies over the top of the page. While that shows through, only its own
      // controls and what they open take the pointer.
      pointerEvents={shouldShowUnderlay ? "auto" : "none"}
      css={{
        "& button, & a, & [data-scope]": {
          pointerEvents: "auto",
        },
        WebkitAppRegion: "drag",
        "& button, & a": {
          WebkitAppRegion: "no-drag"
        },
      }}
    >
      <AnimatePresence initial={false}>
        {!isNarrowViewport && leftSidebarControls}
        {isNarrowViewport && props.graphSwitcher && (
          <Flex key="graph" pl={1} flex="0 1 auto" minWidth={0}>{props.graphSwitcher}</Flex>
        )}
        {currentLocationTools}
        {contentControls || <Spacer />}
        {rightToolbarControls}

        {(shouldShowUnderlay && (
          <Box
            as={motion.div}
            key="header-backdrop"
            className="header-content-backdrop"
            backdropFilter={`blur(10px)`}
            _after={{
              content: "''",
              position: "absolute",
              inset: 0,
              bg: "background.floor",
              transitionProperty: "background",
              transitionTimingFunction: "ease-in-out",
              transitionDuration: "fast",
              opacity: 0.7,
            }}
            position="absolute"
            zIndex={-1}
            borderBottom="1px solid"
            borderColor="separator.divider"
            height="100%"
            top={0}
            // A docked sidebar starts after the left inset; `left` below does not count it.
            marginLeft={isLeftSidebarDocked ? "var(--safe-area-inset-left)" : 0}
            right={0}
            initial={{ opacity: 0, left: isLeftSidebarDocked ? mainSidebarWidth : 0 }}
            variants={variants}
            animate={[
              isLeftSidebarDocked && "isLeftSidebarOpen",
              shouldShowUnderlay && "visible"
            ].filter(Boolean)}
            exit={{ opacity: 0 }}
          />
        ))}
      </AnimatePresence>
    </Flex>);
};
