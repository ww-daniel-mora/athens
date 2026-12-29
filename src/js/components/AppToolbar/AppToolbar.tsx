import React from 'react';
import {
  ChatBubbleFillIcon,
  ChatBubbleIcon,
  MenuIcon,
  RightSidebarIcon,
  SearchIcon,
} from '@/Icons/Icons';
import { Box, Button, ButtonGroup, ButtonGroupProps, ButtonProps, Flex, IconButton, Text } from '@chakra-ui/react';
import { AnimatePresence } from 'framer-motion';
import { DictationStage, dictationButton } from '@/Dictation/dictationButton';
import { LayoutContext } from "@/Layout/useLayoutState";
import { reusableToast } from '@/utils/reusableToast';
import { toaster } from '@/utils/toaster';
import { SimpleTooltip } from '@/utils/SimpleTooltip';

const ToolbarButtonGroup = (props: ButtonGroupProps) => (
  <ButtonGroup variant="ghost" colorPalette="subtle" size="sm" alignItems="center" {...props} />
);

export interface AppToolbarProps {
  /** The name of the page, shown once its title is scrolled away. */
  pageName?: string;
  /** The menu of the page, beside its name. */
  pageMenu?: React.ReactNode;
  isLeftSidebarOpen: boolean;
  isRightSidebarOpen: boolean;
  onPressLeftSidebarToggle(): void;
  onPressRightSidebarToggle(): void;
  onPressSearch(): void;
  /** The bell, for while the left menu is hidden. */
  notifications?: React.ReactNode;
  /** Which graph is open. */
  graphSwitcher?: React.ReactNode;
  /** The others who look at this page. */
  people?: React.ReactNode;
  /** Whether comments are shown. */
  isShowComments?: boolean;
  /** Leave out when the instance has no comments. */
  onClickComments?(): void;
  /** What the microphone button shows. Leave out when there is no dictation. */
  dictation?: DictationStage | null;
  /** The keys that do the same, as the user reads them. */
  dictationKeys?: string;
  onDictate?(): void;
}

interface PageButtonProps extends ButtonProps {
  /** The accessible name and the tooltip. It has `word` in it. */
  name: string;
  keys?: string;
  word: string;
}

/** A button of the page's line: an icon, and a word where the line has room for it. */
const PageButton = ({ name, keys, word, children, ...rest }: PageButtonProps) => (
  <SimpleTooltip label={keys ? `${name} (${keys})` : name}>
    <Button aria-label={name} px={2} gap={1.5} backgroundImage="var(--athens-button-image)" boxShadow="var(--athens-button-shadow)" border="var(--athens-button-edge)" {...rest}>
      {children}
      <Text as="span" css={{ display: 'none', '@container page-line (min-width: 34rem)': { display: 'inline' } }}>
        {word}
      </Text>
    </Button>
  </SimpleTooltip>
);

const DictationToolbarButton = ({ stage, keys, onClick }: { stage: DictationStage; keys?: string; onClick?(): void }) => {
  const { name, label, color, disabled, Icon } = dictationButton(stage);
  return (
    <PageButton
      className="dictation-button"
      name={name}
      keys={keys}
      word={label}
      aria-disabled={disabled || undefined}
      {...(disabled ? { color: 'foreground.tertiary' }
        : color ? { color, 'data-active': true }
          : { color: 'accentContrast', bg: 'accent', _hover: { bg: 'accent', opacity: 0.9 }, ml: 1 })}
      // Taking the press keeps focus and the caret in the editor.
      onMouseDown={(e: React.MouseEvent) => e.preventDefault()}
      onClick={disabled ? undefined : onClick}
    >
      <Icon />
    </PageButton>
  );
};

/**
 * The line at the top. Its left end belongs to the left menu, and has the way back to it and
 * what is needed most while it is hidden. The rest belongs to the page, and ends where the
 * right sidebar begins.
 */
export const AppToolbar = (props: AppToolbarProps): React.ReactElement => {
  const {
    pageName,
    pageMenu,
    isLeftSidebarOpen,
    isRightSidebarOpen,
    isShowComments,
    onClickComments,
  } = props;
  const {
    toolbarRef,
    toolbarHeight,
    mainSidebarWidth,
    unsavedRightSidebarWidth,
    isScrolledPastTitle,
    isNarrowViewport,
    mobileRightDrawerOpen,
    setMobileRightDrawerOpen,
  } = React.useContext(LayoutContext);

  // On a narrow screen the right sidebar is a drawer, and opening it does not
  // change the saved setting of the docked one.
  const onPressRightSidebarToggle = isNarrowViewport
    ? () => setMobileRightDrawerOpen(!mobileRightDrawerOpen)
    : props.onPressRightSidebarToggle;
  const isRightSidebarShown = isNarrowViewport ? mobileRightDrawerOpen : isRightSidebarOpen;
  const isRightSidebarDocked = isRightSidebarOpen && !isNarrowViewport;
  const isLeftSidebarDocked = isLeftSidebarOpen && !isNarrowViewport;
  const edge = "calc(var(--panel-gap) + var(--panel-edge))";
  const commentsToggleToastRef = React.useRef(null);

  const toggleComments = () => {
    onClickComments();
    reusableToast(toaster, commentsToggleToastRef, {
      title: isShowComments ? "Comments hidden" : "Comments shown",
      type: "info",
      duration: 5000,
    });
  };

  const menuEnd = (
    <Flex
      key="menu end"
      // Lines up with a docked sidebar.
      minWidth={isLeftSidebarDocked ? `calc(${mainSidebarWidth}px + var(--panel-gap))` : 0}
      flexShrink={0}
      height="100%"
      alignItems="center"
      // While the menu is hidden, this corner is what is left of it.
      className={`chakra-theme menu-letters${isLeftSidebarDocked ? '' : ' menu-surface'}`}
      borderBottomRightRadius="md"
      borderTopLeftRadius="calc(var(--panel-corner) - var(--panel-edge))"
    >
      <ToolbarButtonGroup pr={3} pl={4}>
        <IconButton
          aria-label={isLeftSidebarDocked ? "Hide navigation" : "Show navigation"}
          onClick={props.onPressLeftSidebarToggle}
        >
          <MenuIcon />
        </IconButton>
        {props.graphSwitcher}
        {!isLeftSidebarDocked && (
          <>
            <SimpleTooltip label="Find or create a page">
              <IconButton aria-label="Search" onClick={props.onPressSearch}><SearchIcon /></IconButton>
            </SimpleTooltip>
            {props.notifications}
          </>
        )}
      </ToolbarButtonGroup>
    </Flex>
  );

  return (
    <Flex
      ref={toolbarRef}
      height={`calc(${toolbarHeight} + var(--safe-area-inset-top))`}
      pt="var(--safe-area-inset-top)"
      pl="var(--safe-area-inset-left)"
      pr={isRightSidebarDocked ? 0 : "var(--safe-area-inset-right)"}
      alignItems="center"
      position="fixed"
      // A theme can leave space around the panels.
      top={edge}
      left={edge}
      right={isRightSidebarDocked ? `calc(${unsavedRightSidebarWidth}vw + var(--safe-area-inset-right) + var(--panel-gap) + ${edge})` : edge}
      zIndex={2}
      bottom="auto"
      className={`toolbar chakra-theme ${isNarrowViewport ? 'menu-letters menu-surface' : 'line-surface'}`}
      // It lies over the top of the page. While that shows through, only its own
      // controls and what they open take the pointer.
      pointerEvents={isScrolledPastTitle["mainContent"] ? "auto" : "none"}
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
        {!isNarrowViewport && menuEnd}
        {isNarrowViewport && props.graphSwitcher && (
          <Flex key="graph" pl={1} flex="0 1 auto" minWidth={0}>{props.graphSwitcher}</Flex>
        )}
        <Flex
          key="page line"
          flex="1 1 0%"
          minWidth={0}
          alignSelf="stretch"
          alignItems="center"
          justifyContent="flex-end"
          position="relative"
          css={{ containerType: 'inline-size', containerName: 'page-line' }}
        >
          {!isNarrowViewport && (
            <Box
              className="header-content-backdrop"
              position="absolute"
              zIndex={-1}
              top="calc(-1 * var(--safe-area-inset-top))"
              right={isRightSidebarDocked ? 0 : "calc(-1 * var(--safe-area-inset-right))"}
              bottom={0}
              left={0}
              borderBottom="1px solid"
              borderColor={isScrolledPastTitle["mainContent"] ? 'separator.divider' : 'transparent'}
              css={{
                backgroundColor: isScrolledPastTitle["mainContent"] ? 'var(--athens-line)' : 'var(--athens-line-at-top)',
                backgroundImage: 'var(--athens-line-image)',
              }}
            />
          )}
          <ToolbarButtonGroup key="page name" flex="1 1 0%" minWidth={0} pl={4} pr={2} gap={1}>
            {isScrolledPastTitle["mainContent"] && pageName && (
              <>
                <Text truncate fontSize="sm" fontWeight="semibold">{pageName}</Text>
                {pageMenu}
              </>
            )}
          </ToolbarButtonGroup>
          <ToolbarButtonGroup key="page tools" pr={3} flex="0 0 auto" gap={1}>
            {props.people}
            {onClickComments && (
              <PageButton
                name={isShowComments ? "Hide comments" : "Show comments"}
                word="Comments"
                onClick={toggleComments}
              >
                {isShowComments ? <ChatBubbleFillIcon /> : <ChatBubbleIcon />}
              </PageButton>
            )}
            <PageButton
              name={isRightSidebarShown ? 'Hide right sidebar' : 'Show right sidebar'}
              word="Sidebar"
              data-active={isRightSidebarShown || undefined}
              onClick={onPressRightSidebarToggle}
            >
              <RightSidebarIcon />
            </PageButton>
            {/* Below md the navigation bar has it. */}
            {!isNarrowViewport && props.dictation && (
              <DictationToolbarButton stage={props.dictation} keys={props.dictationKeys} onClick={props.onDictate} />
            )}
          </ToolbarButtonGroup>
        </Flex>
      </AnimatePresence>
    </Flex>);
};
