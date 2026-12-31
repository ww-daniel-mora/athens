import { Box, Flex } from "@chakra-ui/react";
import { AnimatePresence, motion } from "framer-motion";
import * as React from "react";
import { LayoutContext, layoutAnimationProps } from "./useLayoutState";

/** The menu that stands open at the left of a wide screen, where the theme has one. */
export const MainSidebar = (props) => {
  const { children, isMainSidebarOpen } = props;
  const { mainSidebarWidth, toolbarHeight, hasLeftMenu } = React.useContext(LayoutContext);

  return (
    <AnimatePresence initial={false}>
      {hasLeftMenu && isMainSidebarOpen && (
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
        >
          <Flex
            flexDirection="column"
            height="100%"
            width={`calc(${mainSidebarWidth}px - 2 * var(--panel-edge))`}
            pt={4}
            // On a low screen also the foot of the menu has no room.
            overflowY="auto"
            overscrollBehavior="contain"
          >
            {children}
          </Flex>
        </Box>
      )}
    </AnimatePresence>
  );
};
