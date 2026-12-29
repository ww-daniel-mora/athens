import React from 'react';
import { MenuIcon, SearchIcon } from '@/Icons/Icons';
import { Box, ButtonGroup, ButtonGroupProps, Flex, IconButton, Text } from '@chakra-ui/react';
import { AnimatePresence } from 'framer-motion';
import { LayoutContext } from "@/Layout/useLayoutState";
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
  onPressSearch(): void;
  /** The bell, for while the left menu is hidden. */
  notifications?: React.ReactNode;
  /** Which graph is open. */
  graphSwitcher?: React.ReactNode;
  /** What is about the page: `PageTools` and `DictateButton`, where the theme has them here. */
  tools?: React.ReactNode;
  /** More of the menus in this line, after the graph. */
  first?: React.ReactNode;
  /** The end of this line. */
  last?: React.ReactNode;
  /** The line under this one. */
  second?: React.ReactNode;
}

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
    first,
    last,
  } = props;
  const {
    toolbarRef,
    toolbarHeight,
    mainSidebarWidth,
    unsavedRightSidebarWidth,
    isScrolledPastTitle,
    isNarrowViewport,
    hasLeftMenu,
    pageLineHeight,
  } = React.useContext(LayoutContext);

  const isRightSidebarDocked = isRightSidebarOpen && !isNarrowViewport;
  const isLeftSidebarDocked = hasLeftMenu && isLeftSidebarOpen && !isNarrowViewport;
  const edge = "calc(var(--panel-gap) + var(--panel-edge))";

  const second = isNarrowViewport ? undefined : props.second;
  // With words of the menu in it, it looks like the menu, and never lets the page through.
  const isMenu = !isNarrowViewport && !!(first || second);

  // A theme can have everything elsewhere. Then it has only the name of a page whose title is scrolled away.
  const isEmpty = !isNarrowViewport && !hasLeftMenu && !(props.graphSwitcher || first || last || props.tools);
  if (isEmpty && !isScrolledPastTitle["mainContent"]) return null;

  const menuEnd = (hasLeftMenu || props.graphSwitcher || first) && (
    <Flex
      key="menu end"
      // Lines up with a docked sidebar.
      minWidth={isLeftSidebarDocked ? `calc(${mainSidebarWidth}px + var(--panel-gap))` : 0}
      flexShrink={0}
      height={toolbarHeight}
      alignItems="center"
      // While the menu is hidden, this corner is what is left of it.
      className={`chakra-theme menu-letters${isLeftSidebarDocked || isMenu ? '' : ' menu-surface'}`}
      borderBottomRightRadius="md"
      borderTopLeftRadius="calc(var(--panel-corner) - var(--panel-edge))"
    >
      <ToolbarButtonGroup pr={3} pl={4}>
        {hasLeftMenu && <IconButton
          aria-label={isLeftSidebarDocked ? "Hide navigation" : "Show navigation"}
          onClick={props.onPressLeftSidebarToggle}
        >
          <MenuIcon />
        </IconButton>}
        {props.graphSwitcher}
        {first && <Flex gap={1}>{first}</Flex>}
        {hasLeftMenu && !isLeftSidebarDocked && (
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
      height={`calc(${isNarrowViewport ? toolbarHeight : pageLineHeight} + var(--safe-area-inset-top))`}
      pt="var(--safe-area-inset-top)"
      pl="var(--safe-area-inset-left)"
      pr={isRightSidebarDocked ? 0 : "var(--safe-area-inset-right)"}
      alignItems={isNarrowViewport ? 'center' : 'flex-start'}
      position="fixed"
      // A theme can leave space around the panels.
      top={edge}
      left={edge}
      right={isRightSidebarDocked ? `calc(${unsavedRightSidebarWidth}vw + var(--safe-area-inset-right) + var(--panel-gap) + ${edge})` : edge}
      zIndex={2}
      bottom="auto"
      className={`toolbar chakra-theme ${isNarrowViewport || isMenu ? 'menu-letters menu-surface' : 'line-surface'}`}
      // It lies over the top of the page. While that shows through, only its own
      // controls and what they open take the pointer.
      pointerEvents={isMenu || isScrolledPastTitle["mainContent"] ? "auto" : "none"}
      css={{
        "& button, & a, & [data-scope]": {
          pointerEvents: "auto",
        },
        ...(isMenu && {
          borderRadius: 'calc(var(--panel-corner) - var(--panel-edge)) calc(var(--panel-corner) - var(--panel-edge)) 0 0',
          borderBottom: '1px solid var(--athens-divider)',
          flexWrap: 'wrap',
          containerType: 'inline-size',
          containerName: 'menu-line',
        }),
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
          height={isNarrowViewport ? '100%' : toolbarHeight}
          alignItems="center"
          justifyContent="flex-end"
          position="relative"
          css={{ containerType: 'inline-size', containerName: 'page-line' }}
        >
          {!isNarrowViewport && !isMenu && (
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
            {props.tools && <Flex gap={1} alignItems="center">{props.tools}</Flex>}
            {!isNarrowViewport && last}
          </ToolbarButtonGroup>
        </Flex>
        {second && (
          <Flex
            key="second line"
            // A docked menu has the space under its end of the first line.
            flex={isLeftSidebarDocked ? `0 0 calc(100% - ${mainSidebarWidth}px - var(--panel-gap))` : '0 0 100%'}
            marginInlineStart="auto"
            height={`calc(${pageLineHeight} - ${toolbarHeight})`}
            alignItems="stretch"
            gap={1}
            px={4}
            borderTop="1px solid var(--athens-divider)"
          >
            {second}
          </Flex>
        )}
      </AnimatePresence>
    </Flex>);
};
