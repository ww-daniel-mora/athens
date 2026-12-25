import { Box, Flex } from "@chakra-ui/react";
import { AnimatePresence, motion } from "framer-motion";
import * as React from "react";
import { LayoutContext, layoutAnimationTransition } from "./useLayoutState";
import { useInView } from 'react-intersection-observer';

/** Main Content */
export const MainContent = ({ children, isRightSidebarOpen: isRightSidebarOpenProp, railWidth = 0 }) => {
  const {
    toolbarHeight,
    mainContentRef,
    isResizingLayout,
    isScrolledPastTitle,
    setIsScrolledPastTitle,
    unsavedRightSidebarWidth,
    isNarrowViewport
  } = React.useContext(LayoutContext);

  // On a narrow viewport the right sidebar floats over the content (see
  // RightSidebar.tsx/doc/adr/0028-mobile-responsive-web.md) rather than
  // pushing it - reserving padding for the persisted desktop preference
  // here would squeeze the content even though nothing is actually
  // pushing it aside.
  const isRightSidebarOpen = isNarrowViewport ? false : isRightSidebarOpenProp;

  const { ref: markerRef, inView } = useInView({ threshold: 0 });

  React.useEffect(() => {
    if (inView) {
      if (isScrolledPastTitle["mainContent"]) {
        setIsScrolledPastTitle(prev => ({ ...prev, "mainContent": false }));
      }
    } else {
      if (!isScrolledPastTitle["mainContent"]) {
        setIsScrolledPastTitle(prev => ({ ...prev, "mainContent": true }));
      }
    }
  }, [inView, setIsScrolledPastTitle]);

  return (
    // AnimatePresence is required to prevent
    // the content from jumping when the sidebar starts open
    <AnimatePresence initial={false}>
      <Flex
        zIndex={1}
        ref={mainContentRef}
        as={motion.main}
        key="main content"
        // Stable selector for anything that needs this component's own
        // sidebar-aware width/height (e.g. graph.cljs's canvas sizing,
        // which previously measured #app's parent - the full window,
        // sidebar included - instead of the actual available content area).
        className="main-content"
        flex="1 1"
        position="relative"
        flexDir="column"
        alignItems="center"
        justifyContent="stretch"
        display="flex"
        overflowY="auto"
        // Clears the toolbar's extra height at the top and the gesture bar
        // below the last block. Left and right are padded on #main-layout
        // (views.cljs), since paddingRight here is already animated.
        pt="var(--safe-area-inset-top)"
        pb="var(--safe-area-inset-bottom)"
        css={{
          "--app-header-height": toolbarHeight,
        }}
        // `transition` must stay nested inside `animate` here, never a
        // top-level prop on this Flex (as={motion.div} above) - see
        // useLayoutState.tsx's layoutAnimationProps comment for why.
        animate={{
          // The comments rail is absolutely positioned inside this
          // element, so the padding is what stops it overlapping the
          // prose. Reserved for as long as comments are switched on
          // rather than only on pages that happen to have discussion:
          // the alternative reflows the whole document the moment
          // someone leaves the first comment on a page. A side benefit
          // is that it caps the line length, which runs past 120
          // characters at 1280px without it.
          paddingRight: isRightSidebarOpen
            ? `calc(${unsavedRightSidebarWidth}vw + ${railWidth}px)`
            : railWidth,
          transition: isResizingLayout ? {
            ...layoutAnimationTransition,
            mass: 0,
          } : layoutAnimationTransition
        }}
      >
        <Box
          aria-hidden
          position="absolute"
          ref={markerRef}
          height="20px"
          top={0}
        />
        {children}
      </Flex>
    </AnimatePresence>
  );
};
