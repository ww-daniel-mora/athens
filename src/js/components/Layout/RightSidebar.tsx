import * as React from "react";
import { LayoutContext, layoutAnimationProps, layoutAnimationTransition } from "./useLayoutState";
import { AnimatePresence, motion } from 'framer-motion';
import { RightSidebarResizeControl } from "./RightSidebarResizeControl";
import { XmarkIcon, ChevronDownVariableIcon, ArrowLeftOnBoxIcon, MenuIcon } from '@/Icons/Icons';
import { Flex, ButtonGroup, Button, Text, IconButton, Box, Collapsible, VStack, BoxProps } from '@chakra-ui/react';
import { useInView } from 'react-intersection-observer';
import { SimpleTooltip } from '@/utils/SimpleTooltip';

/** Right Sidebar */


interface RightSidebarProps extends BoxProps {
  isOpen: boolean;
  onResize: (size: number) => void;
  rightSidebarWidth: number;
}

export const RightSidebar = (props: RightSidebarProps) => {
  const { children, onResize, isOpen: isPersistedOpen } = props;
  const {
    toolbarHeight,
    isScrolledPastTitle,
    setIsScrolledPastTitle,
    isResizingLayout,
    unsavedRightSidebarWidth,
    isNarrowViewport,
    mobileRightDrawerOpen,
    setMobileRightDrawerOpen
  } = React.useContext(LayoutContext);

  // Same split as MainSidebar.tsx: the ephemeral mobile drawer state on a
  // narrow viewport, the persisted cross-device preference otherwise - see
  // doc/adr/0028-mobile-responsive-web.md.
  const isOpen = isNarrowViewport ? mobileRightDrawerOpen : isPersistedOpen;

  const { ref: markerRef, inView } = useInView({ threshold: 0 });

  React.useEffect(() => {
    if (inView) {
      if (isScrolledPastTitle["rightSidebar"]) {
        setIsScrolledPastTitle(prev => ({ ...prev, "rightSidebar": false }));
      }
    } else {
      if (!isScrolledPastTitle["rightSidebar"]) {
        setIsScrolledPastTitle(prev => ({ ...prev, "rightSidebar": true }));
      }
    }
  }, [inView, setIsScrolledPastTitle]);

  // `transition` here must stay nested inside `animate`, never a top-level
  // prop on the Box below (Box uses as={motion.div}) - see
  // useLayoutState.tsx's layoutAnimationProps comment for why.
  const layoutAnimation = {
    ...layoutAnimationProps(unsavedRightSidebarWidth + "vw"),
    animate: {
      width: unsavedRightSidebarWidth + "vw",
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
        <>
          {isNarrowViewport && (
            <Box
              as={motion.div}
              key="right sidebar backdrop"
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              position="fixed"
              inset={0}
              bg="blackAlpha.500"
              // Above MainContent (also zIndex 1, and later in the DOM), or taps
              // on the dimmed page reach the page instead of closing the drawer.
              // The drawer itself is zIndex 2 too and follows, so it stays on top.
              zIndex={2}
              onClick={() => setMobileRightDrawerOpen(false)}
            />
          )}
          <Box
          as={motion.div}
          {...layoutAnimation}
          zIndex={isNarrowViewport ? 2 : 1}
          bg="background.floor"
          transitionProperty="background"
          transitionTimingFunction="ease-in-out"
          transitionDuration="fast"
          borderLeft="1px solid"
          borderColor="separator.divider"
          height="var(--app-height)"
          position="fixed"
          id="right-sidebar"
          inset={0}
          left="auto"
          // Stands clear of a cutout on the right, where MainContent's reserved
          // space ends too, keeping its width. The shadow paints the strip left.
          right="var(--safe-area-inset-right)"
          boxShadow="var(--safe-area-inset-right) 0 0 {colors.background.floor}"
        >
          <RightSidebarResizeControl
            onResizeSidebar={onResize}
          />
          <Box
            pt={`calc(${toolbarHeight} + 0.5rem + var(--safe-area-inset-top))`}
            width={unsavedRightSidebarWidth + "vw"}
            overflowX="hidden"
            overflowY="auto"
            height="100%"
            position="relative"
            pb="calc(2.5rem + var(--safe-area-inset-bottom))"
          >
            <Box
              aria-hidden
              position="absolute"
              ref={markerRef}
              height="20px"
              top={0}
            />
            {children}
          </Box>
          </Box>
        </>
      )}
    </AnimatePresence>
  );
};

export const SidebarItem = ({ title, type, isOpen, onToggle, onRemove, onNavigate, dragHandleProps, children }) => {
  const className = { "page": "node-page", "block": "block-page", "graph": "graph-page" }[type];
  return (
    <VStack
      bg="background.upper"
      borderRadius="md"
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
        alignItems="center"
        justifyContent="center"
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
          <ChevronDownVariableIcon
            boxSize={4}
            mr={-2}
            transform={isOpen ? undefined : "rotate(-90deg)"}
            transitionProperty="common"
            transitionDuration="0.15s"
            transitionTimingFunction="ease-in-out"
            justifySelf="center" />
          <Text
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
        >
          {/* The keyboard's way to drag. A pointer drags the header itself,
              so this shows only while it has focus. */}
          <IconButton
            {...dragHandleProps}
            aria-label={`Reorder ${title}`}
            srOnly
            _focusVisible={{ srOnly: false }}
          ><MenuIcon /></IconButton>
          <SimpleTooltip label="Open">
            <IconButton
              onClick={onNavigate}
              aria-label="Close"
            ><ArrowLeftOnBoxIcon /></IconButton>
          </SimpleTooltip>
          <SimpleTooltip label="Remove from Sidebar">
            <IconButton
              onClick={onRemove}
              aria-label="Close"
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
        // Previously a `"> *:last-child": { mb: 2 }` rule via the `css`
        // prop - Chakra v3's css prop only treats an object key as a
        // selector if it contains `&` (see conditions.js's
        // SPECIAL_KEY_REGEX, and AllPagesTable.tsx's columnWidthCss for the
        // full mechanism); this key had no `&` at all, so it silently
        // generated no CSS (confirmed against document.styleSheets: no
        // matching rule ever existed). `pb` directly on the container is
        // actually the more correct fix, not just a substitute: this
        // Collapsible.Content only exists in the DOM while open
        // (Collapsible.Root's unmountOnExit), so padding on the container
        // itself already gets the "only when open" behavior the original
        // :last-child selector was trying to achieve, with no selector
        // needed at all.
        onPointerDown={(e) => { e.stopPropagation() }}
      >
        {children}
      </Collapsible.Content>
      </Collapsible.Root>
    </VStack >
  );
};
