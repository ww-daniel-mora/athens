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

// Every caller of layoutAnimationProps spreads its result onto a Chakra
// component with `as={motion.div}` (RightSidebar, MainSidebar,
// AppToolbar). That combination is a documented Chakra/framer-motion
// conflict when a *top-level* `transition` prop is also passed directly to
// the component - Chakra's style layer treats `transition` as a CSS style
// prop (expects a string) and silently corrupts the rest of that render's
// style resolution (confirmed live: see FieldSlot.tsx's own comments, and
// chakra-ui/chakra-ui#2538/#5883/
// #7062). This helper is safe today only because `transition` here lives
// *nested inside* the `animate` target object, never promoted to a
// top-level prop on the component - keep it that way. If a future change
// needs transition control that isn't expressible inside `animate`, don't
// add a top-level `transition=` prop to any `as={motion.div}` call site -
// switch that site to a plain motion.div with no Chakra component sharing
// the node instead (the fix already applied twice this project).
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
  const { rightSidebarWidth, currentRouteKey, isRightSidebarPersistedOpen, rightSidebarItemCount, isGraphLoading } = props;

  const mainContentRef = React.useRef();
  const toolbarRef = React.useRef();
  const [mainSidebarWidth, setMainSidebarWidth] = React.useState(300);
  const [unsavedRightSidebarWidth, setUnsavedRightSidebarWidth] = React.useState(rightSidebarWidth);
  const [isResizingLayout, setIsResizingLayout] = React.useState(false);
  const [isScrolledPastTitle, setIsScrolledPastTitle] = React.useState({});
  const toolbarHeight = "3rem";

  // A layout decision (does either sidebar have room to stay docked), so
  // viewport width is the correct signal here - see
  // doc/adr/0028-mobile-responsive-web.md's Rule 1. Same breakpoint tokens
  // SettingsShell.tsx already uses for its own responsive dialog chrome.
  const isNarrowViewport = useBreakpointValue({ base: true, md: false }) ?? false;

  // Deliberately NOT persisted, unlike :left-sidebar/open and
  // the right sidebar's open state (real graph properties on the user's own page,
  // shared across every device that user logs into - see
  // athens.views.left_sidebar.subs and athens.features.right-sidebar.core). A docked panel's
  // open/closed state is a durable cross-device preference; a mobile
  // drawer's is a transient per-load session detail. Reinterpreting the
  // same persisted boolean for both would mean opening the drawer on a
  // phone silently closes the sidebar on desktop next login - keeping them
  // as genuinely separate state is what avoids that, not a workaround for
  // it. Always starts closed: a first mobile page load should show
  // content, not an immediately-open overlay covering it.
  const [mobileLeftDrawerOpen, setMobileLeftDrawerOpen] = React.useState(false);
  const [mobileRightDrawerOpen, setMobileRightDrawerOpen] = React.useState(false);

  // Standard mobile-drawer UX for the LEFT drawer specifically: navigating
  // closes it, the same as tapping the backdrop does. Without this,
  // opening the drawer to reach the "Find or Create a Page" search (it
  // lives inside the drawer content) left it open as a persistent overlay
  // for the rest of the session - confirmed live, not a hypothetical.
  // Skips the very first render (a route "changing" from nothing to the
  // initial route on mount isn't a navigation to close anything for).
  //
  // Deliberately NOT applied to the right drawer. It used to close both,
  // but the right sidebar is a persistent reference panel (open-in-
  // sidebar, block-ref context menus, notifications - see the effect
  // below), not a navigation affordance like the left one - closing it on
  // every navigation fought the very mechanism that's supposed to open
  // it: isRightSidebarPersistedOpen only *transitions* false->true once,
  // so once it's already true, a later navigation closed the drawer here
  // with nothing left to re-trigger the watcher below and reopen it
  // (confirmed live: opening a kanban card in the sidebar, then
  // navigating anywhere, permanently closed it for the rest of the
  // session even though the persisted flag stayed true the whole time).
  const isFirstRouteRender = React.useRef(true);
  React.useEffect(() => {
    if (isFirstRouteRender.current) {
      isFirstRouteRender.current = false;
      return;
    }
    setMobileLeftDrawerOpen(false);
  }, [currentRouteKey]);

  // Every caller of athens.features.right-sidebar.core/open-item! (block-ref context menus, the
  // kanban card shell's open-in-sidebar button, notifications, router.cljs
  // navigation, etc.) only ever sets persisted graph properties, with no way
  // to reach this ephemeral boolean - on a narrow viewport that left the
  // drawer invisibly closed no matter what was opened underneath it
  // (confirmed live: tapping a kanban card's open-in-sidebar icon appeared to
  // do nothing). So something being opened while the graph is on screen - the
  // sidebar switched on, or one more item in it - opens the drawer.
  //
  // What the graph already held when it loaded is not "something being
  // opened": the drawer starts closed (see above). One-directional on
  // purpose - closing the drawer (backdrop tap) must not write back to the
  // persisted property.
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
      setMobileRightDrawerOpen(true);
    }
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
    mainContentRef,
    toolbarRef,
    isNarrowViewport,
    currentRouteKey,
    mobileLeftDrawerOpen,
    setMobileLeftDrawerOpen,
    mobileRightDrawerOpen,
    setMobileRightDrawerOpen,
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
