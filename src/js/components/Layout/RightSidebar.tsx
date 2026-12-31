import * as React from "react";
import { LayoutContext, layoutAnimationProps, layoutAnimationTransition } from "./useLayoutState";
import { AnimatePresence, motion } from 'framer-motion';
import { RightSidebarResizeControl } from "./RightSidebarResizeControl";
import { XmarkIcon, ChevronDownIcon, ArrowLeftOnBoxIcon, MenuIcon } from '@/Icons/Icons';
import { Flex, ButtonGroup, Button, Text, IconButton, Box, Collapsible, VStack, BoxProps } from '@chakra-ui/react';
import { useBackCloses } from '../hooks/useBackCloses';
import { SimpleTooltip } from '@/utils/SimpleTooltip';

/** The pages and blocks that are kept open beside the page. */
interface RightSidebarProps extends BoxProps {
  isOpen: boolean;
  onResize: (size: number) => void;
  /** Closes the docked panel. */
  onClose: () => void;
  rightSidebarWidth: number;
}

export const RightSidebar = (props: RightSidebarProps) => {
  const { children, onResize, onClose, isOpen: isPersistedOpen } = props;
  const {
    toolbarHeight,
    isResizingLayout,
    unsavedRightSidebarWidth,
    isNarrowViewport,
    isKeptOpen,
    setKeptOpen
  } = React.useContext(LayoutContext);

  // On a narrow screen it is a card that hangs from the line at the top, and the page under
  // it stays in use, also for writing. Only the panel of a wide screen keeps whether it is open.
  const isOpen = isNarrowViewport ? isKeptOpen : isPersistedOpen;
  useBackCloses(isKeptOpen, () => setKeptOpen(false));

  // The saved width is a share of a desktop window.
  const width = isNarrowViewport
    ? "calc(100vw - var(--safe-area-inset-left) - var(--safe-area-inset-right) - 1rem)"
    : unsavedRightSidebarWidth + "vw";

  // `transition` stays inside `animate`. As a prop of the Box below, Chakra would
  // take it for the CSS property.
  const layoutAnimation = {
    ...layoutAnimationProps(width),
    animate: {
      width,
      opacity: 1,
      transition: isResizingLayout ? {
        ...layoutAnimationTransition,
        mass: 0,
      } : layoutAnimationTransition
    },
  }

  return (
    <AnimatePresence initial={false}>
      {isOpen && (
          <Box
          as={motion.div}
          {...layoutAnimation}
          zIndex={1}
          className="chakra-theme menu-letters menu-surface"
          transitionProperty="background"
          transitionTimingFunction="ease-in-out"
          transitionDuration="fast"
          border="var(--panel-edge) solid var(--athens-panel-edge-color)"
          borderImage="var(--menu-frame)"
          borderRadius={isNarrowViewport ? "0 0 var(--athens-corner-large) var(--athens-corner-large)" : "var(--panel-corner)"}
          // The card leaves half of what the keyboard leaves to the page.
          height={isNarrowViewport ? `calc((var(--app-height) - ${toolbarHeight} - var(--safe-area-inset-top)) / 2)` : "var(--panel-height)"}
          position="fixed"
          overflow={isNarrowViewport ? "hidden" : undefined}
          id="right-sidebar"
          role="complementary"
          aria-label="Kept open"
          top={isNarrowViewport ? `calc(${toolbarHeight} + var(--safe-area-inset-top))` : "var(--panel-gap)"}
          bottom={isNarrowViewport ? "auto" : "var(--panel-gap)"}
          left="auto"
          // Stands clear of a cutout on the right, where MainContent's reserved
          // space ends too, keeping its width. A shadow paints the strip left.
          right={`calc(var(--safe-area-inset-right) + ${isNarrowViewport ? "0.5rem" : "var(--panel-gap)"})`}
          boxShadow={isNarrowViewport
            ? "var(--athens-popup-shadow)"
            : "inset 1px 0 var(--athens-divider), var(--safe-area-inset-right) 0 0 var(--athens-menu), var(--panel-shadow)"}
        >
          {/* The width of the card is not the saved one, so there is nothing to resize. */}
          {!isNarrowViewport && <RightSidebarResizeControl
            onResizeSidebar={onResize}
          />}
          <Flex direction="column" width={width} height="100%">
            {/* The pin over the card closes it. */}
            {!isNarrowViewport && <Flex
              as="header"
              alignItems="center"
              justifyContent="flex-end"
              flexShrink={0}
              height={`calc(${toolbarHeight} + var(--safe-area-inset-top))`}
              pt="var(--safe-area-inset-top)"
              px={3}
            >
              <IconButton
                aria-label="Close kept pages"
                variant="ghost"
                colorPalette="subtle"
                size="sm"
                onClick={onClose}
              ><XmarkIcon /></IconButton>
            </Flex>}
            <Box
              className="right-sidebar-content"
              flex="1 1 0%"
              minHeight={0}
              overflowX="hidden"
              overflowY="auto"
              position="relative"
              pt={isNarrowViewport ? 2 : 0}
              pb={isNarrowViewport ? 4 : "calc(2.5rem + var(--safe-area-inset-bottom))"}
            >
              {children}
            </Box>
          </Flex>
          </Box>
      )}
    </AnimatePresence>
  );
};

export const SidebarItem = ({ title, type, isOpen, onToggle, onRemove, onNavigate, headerDragProps, dragHandleProps, children }) => {
  // An open page or block begins with its own title, so the header does not say it too.
  const isTitleBelow = isOpen && type !== "graph";
  const className = { "page": "node-page", "block": "block-page", "graph": "graph-page" }[type];
  return (
    <VStack
      className="chakra-theme page-surface"
      bg="background.upper"
      borderRadius="md"
      border="var(--athens-card-edge)"
      boxShadow="var(--athens-card-shadow)"
      overflow="hidden"
      align="stretch"
      position="relative"
      gap={0}
      mx={4}
      css={{
        "--page-padding": "0rem",
        "--page-left-gutter-width": "1em",
        "--page-right-gutter-width": "3em",
      }}
      mt={2}
    >
      <Flex
        className="sidebar-item-header"
        alignItems="center"
        justifyContent="center"
        {...headerDragProps}
      >
        <Button
          onClick={onToggle}
          colorPalette="subtle"
          justifyContent="flex-start"
          variant="ghost"
          size="sm"
          display="flex"
          flex="1 1 100%"
          borderRadius="0"
          gap={2}
          p={2}
          px={4}
          pr={20}
          height="auto"
          textAlign="left"
          overflow="hidden"
          whiteSpace="nowrap"
        >
          <ChevronDownIcon
            boxSize={4}
            mr={-2}
            transform={isOpen ? undefined : "rotate(-90deg)"}
            transitionProperty="common"
            transitionDuration="0.15s"
            transitionTimingFunction="ease-in-out"
            justifySelf="center" />
          <Text
            srOnly={isTitleBelow}
            noOfLines={0}
            overflow="hidden"
            textOverflow="ellipsis"
          >{title}</Text>
        </Button>
        <ButtonGroup
          colorPalette="subtle"
          variant="ghost"
          size="xs"
          position="absolute"
          right={0}
          top={0}
          px={2}
          py={1}
          // A finger held on one of these reads its name, and drags nothing.
          onTouchStart={(event) => event.stopPropagation()}
        >
          {/* The keyboard's way to drag. A pointer drags the header itself,
              so this shows only while it has focus. */}
          <IconButton
            {...dragHandleProps}
            aria-label={`Reorder ${title}`}
            srOnly
            _focusVisible={{ srOnly: false }}
          ><MenuIcon /></IconButton>
          <SimpleTooltip label="Open in main view">
            <IconButton
              onClick={onNavigate}
              aria-label="Open in main view"
            ><ArrowLeftOnBoxIcon /></IconButton>
          </SimpleTooltip>
          <SimpleTooltip label="Remove">
            <IconButton
              onClick={onRemove}
              aria-label="Remove"
            ><XmarkIcon /></IconButton>
          </SimpleTooltip>
        </ButtonGroup>
      </Flex>
      <Collapsible.Root open={isOpen} unmountOnExit>
      <Collapsible.Content
        className={className}
        zIndex={1}
        px={4}
        pb={2}
      >
        {children}
      </Collapsible.Content>
      </Collapsible.Root>
    </VStack >
  );
};
