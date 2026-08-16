import * as React from "react";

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
// component with `as={motion.div}` (RightSidebar, MainSidebar, MainContent,
// AppToolbar). That combination is a documented Chakra/framer-motion
// conflict when a *top-level* `transition` prop is also passed directly to
// the component - Chakra's style layer treats `transition` as a CSS style
// prop (expects a string) and silently corrupts the rest of that render's
// style resolution (confirmed live: see TaskCreationField.tsx/
// AnimatedTaskRow.tsx's own comments, and chakra-ui/chakra-ui#2538/#5883/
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
  const { rightSidebarWidth } = props;

  const mainContentRef = React.useRef();
  const toolbarRef = React.useRef();
  const [mainSidebarWidth, setMainSidebarWidth] = React.useState(300);
  const [unsavedRightSidebarWidth, setUnsavedRightSidebarWidth] = React.useState(rightSidebarWidth);
  const [isResizingLayout, setIsResizingLayout] = React.useState(false);
  const [isScrolledPastTitle, setIsScrolledPastTitle] = React.useState({});
  const toolbarHeight = "3rem";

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
  };
};

export const LayoutProvider = (props) => {
  const { children, ...rest } = props;
  const layoutState = useLayoutState(rest);

  return <LayoutContext.Provider value={layoutState}>
    {children}
  </LayoutContext.Provider>;
}
