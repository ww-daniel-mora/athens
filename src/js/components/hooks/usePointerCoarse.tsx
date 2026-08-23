import * as React from "react";

// The one input-mode signal doc/adr/0028-mobile-responsive-web.md's Rule 1
// prescribes for interaction-pattern decisions (which driver to wire up,
// whether a hover-only affordance needs a tap equivalent) - deliberately
// NOT a viewport-width breakpoint (useBreakpointValue/useMediaQuery,
// already used elsewhere in this codebase for genuine *layout* decisions
// like useLayoutState.tsx's isNarrowViewport). A touch laptop at 1440px
// and a narrow desktop browser window both exist; neither matches "narrow
// means touch, wide means mouse." Same shape as Chakra's own
// useBreakpointValue - a live-subscribed matchMedia read, not a one-shot
// check at mount.
export const usePointerCoarse = () => {
  const [isCoarse, setIsCoarse] = React.useState(
    () => typeof window !== "undefined" && window.matchMedia("(pointer: coarse)").matches
  );

  React.useEffect(() => {
    const mql = window.matchMedia("(pointer: coarse)");
    const onChange = (e) => setIsCoarse(e.matches);
    mql.addEventListener("change", onChange);
    setIsCoarse(mql.matches);
    return () => mql.removeEventListener("change", onChange);
  }, []);

  return isCoarse;
};
