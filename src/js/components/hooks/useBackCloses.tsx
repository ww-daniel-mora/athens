import * as React from "react";
import { LayoutContext } from "../Layout/useLayoutState";
import { coverPage } from "../utils/overlayHistory";

/**
 * On a narrow screen, while `isOpen`, back calls `onClose` instead of leaving the page, and
 * going to a page calls it too. Give `routeKey` when what is open stays open
 * across navigation. From `md` up history is left alone.
 */
export const useBackCloses = (isOpen: boolean, onClose: () => void, routeKey?: string) => {
  // What opens can also be mounted outside a layout, as in stories.
  const covers = !!React.useContext(LayoutContext)?.isNarrowViewport && isOpen;
  const close = React.useRef(onClose);
  close.current = onClose;

  React.useEffect(() => {
    if (!covers) return;
    return coverPage(() => close.current(), routeKey !== undefined);
  }, [covers, routeKey]);
};
