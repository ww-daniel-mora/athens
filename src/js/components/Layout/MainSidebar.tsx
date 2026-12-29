import { Box, Flex } from "@chakra-ui/react";
import { motion } from "framer-motion";
import * as React from "react";
import { AnimatePresence } from "framer-motion";
import { LayoutContext, layoutAnimationProps } from "./useLayoutState";
import { useBackCloses } from "../hooks/useBackCloses";

/**
 * Main Sidebar
 */
export const MainSidebar = (props) => {
  const { children, isMainSidebarOpen } = props;
  const {
    mainSidebarWidth,
    toolbarHeight,
    hasLeftMenu,
    isNarrowViewport,
    mobileLeftDrawerOpen,
    setMobileLeftDrawerOpen
  } = React.useContext(LayoutContext);

  // On a narrow viewport the sidebar floats over the content instead of
  // docking beside it (see doc/adr/0028-mobile-responsive-web.md) - its
  // visibility there is the ephemeral drawer state, not the persisted
  // cross-device :left-sidebar/open preference, so opening it on a phone
  // never touches what desktop sees.
  const isOpen = isNarrowViewport ? mobileLeftDrawerOpen : hasLeftMenu && isMainSidebarOpen;
  useBackCloses(mobileLeftDrawerOpen, () => setMobileLeftDrawerOpen(false));

  return (
    <AnimatePresence initial={false}>
      {isOpen && (
        <>
          {isNarrowViewport && (
            <Box
              as={motion.div}
              key="main sidebar backdrop"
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
              onClick={() => setMobileLeftDrawerOpen(false)}
            />
          )}
          <Box
            as={motion.div}
            userSelect="none"
            key="main sidebar"
            className="chakra-theme menu-letters menu-surface"
            boxShadow="var(--athens-menu-edge), var(--panel-shadow)"
            border="var(--panel-edge) solid var(--athens-panel-edge-color)"
            borderImage="var(--menu-frame)"
            borderRadius="var(--panel-corner)"
            transitionProperty="background"
            transitionTimingFunction="ease-in-out"
            transitionDuration="fast"
            pt={`calc(${toolbarHeight} + var(--safe-area-inset-top))`}
            pb="var(--safe-area-inset-bottom)"
            height="var(--panel-height)"
            position="sticky"
            overflow="hidden"
            overscrollBehavior="contain"
            top={0}
            bottom={0}
            {...layoutAnimationProps(mainSidebarWidth + "px")}
            {...(isNarrowViewport && {
              position: "fixed",
              inset: 0,
              right: "auto",
              zIndex: 2,
              // The drawer reaches the screen's left edge, so it grows by the
              // inset rather than squeezing its content: content-box adds the
              // padding to the animated width. Height then comes from inset: 0,
              // which (unlike an explicit one) still takes off the padding.
              height: "auto",
              boxSizing: "content-box",
              pl: "var(--safe-area-inset-left)"
            })}
          >
            <Flex
              flexDirection="column"
              height="100%"
              width={`calc(${mainSidebarWidth}px - 2 * var(--panel-edge))`}
              pt={4}
            >
              {children}
            </Flex>
          </Box>
        </>
      )}
    </AnimatePresence>
  );
};
