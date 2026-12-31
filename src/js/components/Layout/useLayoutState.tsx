import * as React from "react";
import { useBreakpointValue } from "@chakra-ui/react";
import { useVisualViewport } from "../hooks/useVisualViewport";

export const LayoutContext = React.createContext(null);

export const VIEW_MODES = ["regular", "compact"];

/**
 * Transition properties for layout animation
 */
export const layoutAnimationTransition = {
  damping: 10,
  mass: 0.05,
  type: "spring"
};

// Callers spread the result of layoutAnimationProps onto a Chakra component with
// `as={motion.div}`. `transition` stays inside `animate`: as a prop of the
// component Chakra takes it for the CSS property, and the other styles of that
// render are lost with it (chakra-ui/chakra-ui#2538, #5883, #7062). Where `animate`
// cannot say what is needed, use a plain motion.div.
/**
 * Props used to control layout changes
 */
export const layoutAnimationProps = (openWidth) => ({
  initial: { width: 0, opacity: 0 },
  animate: {
    width: openWidth,
    opacity: 1,
    transition: layoutAnimationTransition
  },
  exit: { width: 0, opacity: 0 }
});

/**
 * Instantiate state for an app layout
 */
export const useLayoutState = (props) => {
  const { rightSidebarWidth, currentRouteKey, isRightSidebarPersistedOpen, rightSidebarItemCount, isGraphLoading, hasLeftMenu, hasSecondLine } = props;

  const mainContentRef = React.useRef();
  const toolbarRef = React.useRef();
  const [mainSidebarWidth, setMainSidebarWidth] = React.useState(300);
  const [unsavedRightSidebarWidth, setUnsavedRightSidebarWidth] = React.useState(rightSidebarWidth);
  const [isResizingLayout, setIsResizingLayout] = React.useState(false);
  const [isScrolledPastTitle, setIsScrolledPastTitle] = React.useState({});
  const toolbarHeight = "3rem";

  // A layout decision (does either sidebar have room to stay docked), so
  // viewport width is the correct signal here - see
  // doc/adr/0028-mobile-responsive-web.md's Rule 1. `athens.screen/narrow?` is
  // the same question asked from ClojureScript. Same breakpoint tokens
  // SettingsShell.tsx already uses for its own responsive dialog chrome.
  const isNarrowViewport = useBreakpointValue({ base: true, md: false }) ?? false;

  // On a wide screen the theme can have a second line under the toolbar.
  const pageLineHeight = hasSecondLine && !isNarrowViewport ? "5.5rem" : toolbarHeight;

  // On a narrow screen the menu and the pages kept open cover the page. Whether they do is
  // not saved, unlike for the docked panels of a wide screen, which are the same on every
  // device of a person.
  const [isMenuOpen, setMenuOpen] = React.useState(false);
  const [isKeptOpen, setKeptOpen] = React.useState(false);

  // They close when the route changes. Going to a page from the app has
  // closed them by then (utils/overlayHistory.ts); this is for an address typed in
  // the browser. The first route is no change.
  const isFirstRouteRender = React.useRef(true);
  React.useEffect(() => {
    if (isFirstRouteRender.current) {
      isFirstRouteRender.current = false;
      return;
    }
    setMenuOpen(false);
    setKeptOpen(false);
  }, [currentRouteKey]);

  // What opens an item in the right sidebar only sets saved graph properties. So
  // something being opened while the graph is on screen - the sidebar switched on,
  // or one more item in it - shows it.
  //
  // What the graph already held when it loaded is not "something being
  // opened". Closing it here does not change what is saved.
  const sidebarSeen = React.useRef<{ isOpen: boolean, itemCount: number } | null>(null);
  React.useEffect(() => {
    if (isGraphLoading) {
      sidebarSeen.current = null;
      return;
    }
    const before = sidebarSeen.current;
    const now = { isOpen: !!isRightSidebarPersistedOpen, itemCount: rightSidebarItemCount };
    sidebarSeen.current = now;
    if (before && isNarrowViewport && now.isOpen && (!before.isOpen || now.itemCount > before.itemCount)) {
      setKeptOpen(true);
    }
    // Nothing is left to show, and the button that closes it is gone.
    if (!now.itemCount) setKeptOpen(false);
  }, [isGraphLoading, isNarrowViewport, isRightSidebarPersistedOpen, rightSidebarItemCount]);

  return {
    mainSidebarWidth,
    setMainSidebarWidth,
    unsavedRightSidebarWidth,
    setUnsavedRightSidebarWidth,
    isResizingLayout,
    setIsResizingLayout,
    isScrolledPastTitle,
    setIsScrolledPastTitle,
    toolbarHeight,
    pageLineHeight,
    hasLeftMenu: hasLeftMenu && !isNarrowViewport,
    keptCount: rightSidebarItemCount,
    currentRouteKey,
    mainContentRef,
    toolbarRef,
    isNarrowViewport,
    isMenuOpen,
    setMenuOpen,
    isKeptOpen,
    setKeptOpen,
  };
};

export const LayoutProvider = (props) => {
  const { children, ...rest } = props;
  const layoutState = useLayoutState(rest);
  useVisualViewport();

  return <LayoutContext.Provider value={layoutState}>
    {children}
  </LayoutContext.Provider>;
}
