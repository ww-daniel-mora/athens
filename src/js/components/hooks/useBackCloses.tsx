import * as React from "react";
import { coverPage } from "../utils/overlayHistory";

/**
 * While `isOpen`, back calls `onClose` instead of leaving the page, and
 * going to a page calls it too. Give `routeKey` when what is open stays open
 * across navigation.
 */
export const useBackCloses = (isOpen: boolean, onClose: () => void, routeKey?: string) => {
  const close = React.useRef(onClose);
  close.current = onClose;

  React.useEffect(() => {
    if (!isOpen) return;
    return coverPage(() => close.current(), routeKey !== undefined);
  }, [isOpen, routeKey]);
};
