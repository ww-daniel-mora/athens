import { Box, Flex } from "@chakra-ui/react";
import * as React from "react";
import { LayoutContext } from "./useLayoutState";
import { useInView } from 'react-intersection-observer';

/** Main Content */
export const MainContent = ({ children, isRightSidebarOpen: isRightSidebarOpenProp, railWidth = 0, references = "below" }) => {
  const {
    toolbarHeight,
    pageLineHeight,
    mainContentRef,
    isScrolledPastTitle,
    setIsScrolledPastTitle,
    unsavedRightSidebarWidth,
    isNarrowViewport
  } = React.useContext(LayoutContext);

  // On a narrow viewport the right sidebar floats over the content (see
  // RightSidebar.tsx/doc/adr/0028-mobile-responsive-web.md) rather than
  // pushing it - reserving room for the persisted desktop preference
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
    // These are style props, not framer's `animate`: Chakra picks the props it
    // forwards by the `div` underneath, so `as={motion.main}` never got them.
    <Flex
      zIndex={1}
      ref={mainContentRef}
      as="main"
      // The comments rail finds what scrolls by this class.
      className="main-content"
      // `Page` puts them there, where it has room for two columns.
      data-references={references}
      height="var(--main-height)"
      border="var(--panel-edge) solid var(--athens-panel-edge-color)"
      borderImage="var(--page-frame)"
      borderRadius="var(--panel-corner)"
      boxShadow="var(--panel-shadow)"
      background="var(--athens-page-image), var(--athens-page)"
      flex="1 1"
      position="relative"
      flexDir="column"
      alignItems="center"
      justifyContent="stretch"
      display="flex"
      overflowY="auto"
      // Clears the toolbar's extra height at the top and the gesture bar
      // below the last block. Left and right are padded on #main-layout
      // (views.cljs).
      pt={`calc(var(--safe-area-inset-top) + ${pageLineHeight} - ${toolbarHeight})`}
      // A bottom bar already stands clear of the gesture bar.
      pb="calc(max(0px, var(--safe-area-inset-bottom) - var(--bottom-bar-height)) + var(--link-offers-room))"
      // The right sidebar is fixed, so make way for it. A margin, so that the
      // comments rail at this element's right edge stays beside it.
      mr={isRightSidebarOpen ? `calc(${unsavedRightSidebarWidth}vw + var(--panel-gap))` : 0}
      // The comments rail is absolutely positioned inside this element, so
      // the padding is what stops it overlapping the prose. Reserved whenever
      // the rail is in use (`rail-width` of athens.features.comments.core), also on a
      // page without discussion: else the first comment on a page would reflow
      // the whole document. It also caps the line length, which runs past 120
      // characters at 1280px without it.
      pr={`${railWidth}px`}
      css={{
        "--app-header-height": toolbarHeight,
        // With the second line that a theme can have.
        "--app-lines-height": pageLineHeight,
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
  );
};
